package com.swadmahal.controller;

import com.swadmahal.dto.OrderResponse;
import com.swadmahal.dto.PlaceOrderRequest;
import com.swadmahal.model.OrderEvent;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final CustomerJwtService customerJwtService;

    // POST /v1/orders/create
    @PostMapping("/create")
    public ResponseEntity<Map<String, String>> placeOrder(
            @RequestBody PlaceOrderRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        try {
            String orderId = orderService.placeOrder(request, phone(authorization));
            return ResponseEntity.ok(Map.of("orderId", orderId));
        } catch (SecurityException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            // Outlet closed / address out of delivery range — shown to the customer as-is.
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        }
    }

    // GET /v1/orders/user/{mobileNumber}
    @GetMapping("/user/{mobileNumber}")
    public ResponseEntity<List<OrderResponse>> getOrders(@PathVariable String mobileNumber) {
        return ResponseEntity.ok(orderService.getOrdersByMobile(mobileNumber));
    }

    // GET /v1/orders/{orderId}
    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrder(
            @PathVariable String orderId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        OrderResponse res = orderService.getOrder(orderId);
        // The customer's delivery code, only for the customer's own login.
        res.setDeliveryOtp(orderService.deliveryOtpFor(orderId, phone(authorization)));
        return ResponseEntity.ok(res);
    }

    /**
     * Internal callback — called by the rider backend when delivery status changes.
     * POST /v1/orders/{orderId}/status
     * Body: { "status": "PICKED_UP", "riderId": 1, "riderName": "Ravi" }
     */
    @PostMapping("/{orderId}/status")
    public ResponseEntity<Map<String, String>> updateStatus(
            @PathVariable String orderId,
            @RequestBody Map<String, Object> body
    ) {
        OrderStatus status = OrderStatus.valueOf((String) body.get("status"));
        Long riderId = body.get("riderId") != null ? Long.valueOf(body.get("riderId").toString()) : null;
        String riderName = (String) body.get("riderName");
        String riderPhone = (String) body.get("riderPhone");
        orderService.updateStatus(orderId, status, riderId, riderName, riderPhone, OrderEvent.Actor.RIDER,
                riderName != null ? "Rider " + riderName : null);
        return ResponseEntity.ok(Map.of("updated", orderId));
    }

    /**
     * Internal callback — the rider backend tells us a rider declined the order
     * before pickup. POST /v1/orders/{orderId}/rider-declined  { "riderId": 3, "riderName": "Pritam" }
     */
    @PostMapping("/{orderId}/rider-declined")
    public ResponseEntity<Map<String, Object>> riderDeclined(
            @PathVariable String orderId,
            @RequestBody Map<String, Object> body
    ) {
        Long riderId = body.get("riderId") != null ? Long.valueOf(body.get("riderId").toString()) : null;
        boolean done = orderService.riderDeclined(orderId, riderId, (String) body.get("riderName"));
        return ResponseEntity.ok(Map.of("updated", done));
    }

    /**
     * Customer-initiated cancellation — only allowed within 60 seconds of
     * placing the order (enforced server-side in OrderService.cancelOrder).
     * POST /v1/orders/{orderId}/cancel
     */
    @PostMapping("/{orderId}/cancel")
    public ResponseEntity<Map<String, String>> cancelOrder(@PathVariable String orderId) {
        try {
            orderService.cancelOrder(orderId);
            return ResponseEntity.ok(Map.of("cancelled", orderId));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // ── Dine-in / Kitchen endpoints ──────────────────────────────────────────

    /**
     * Kitchen dashboard — all active orders (DINE_IN + ONLINE), oldest first.
     * Partner Flutter app polls this every few seconds.
     * GET /v1/orders/active
     */
    @GetMapping("/active")
    public ResponseEntity<List<OrderResponse>> getActiveOrders() {
        List<OrderResponse> orders = orderService.getActiveOrders();
        // Pickup codes go to the partner app only — staff tell the rider at handover.
        Map<String, String> codes = orderService.activePickupOtps();
        orders.forEach(o -> o.setPickupOtp(codes.get(o.getOrderId())));
        return ResponseEntity.ok(orders);
    }

    /**
     * Active dine-in orders only (for table-view on partner app).
     * GET /v1/orders/active/dine-in
     */
    @GetMapping("/active/dine-in")
    public ResponseEntity<List<OrderResponse>> getActiveDineInOrders() {
        return ResponseEntity.ok(orderService.getActiveDineInOrders());
    }

    /**
     * Today's orders for a specific table (e.g. when staff checks Table 3).
     * GET /v1/orders/table/{tableNumber}
     */
    @GetMapping("/table/{tableNumber}")
    public ResponseEntity<List<OrderResponse>> getTableOrders(@PathVariable Integer tableNumber) {
        return ResponseEntity.ok(orderService.getTableOrders(tableNumber));
    }

    /**
     * Partner app updates dine-in order status (NEW → PREPARING → READY → SERVED).
     * PATCH /v1/orders/{orderId}/dine-in-status
     * Body: { "status": "PREPARING" }
     */
    /**
     * Today's served/completed dine-in orders (for billing tab).
     * GET /v1/orders/served/today
     * Optional ?date=YYYY-MM-DD to fetch a specific date.
     */
    @GetMapping("/served/today")
    public ResponseEntity<List<OrderResponse>> getServedToday(
            @RequestParam(required = false) String date) {
        LocalDate d = date != null ? LocalDate.parse(date) : LocalDate.now();
        return ResponseEntity.ok(orderService.getServedOrdersByDate(d));
    }

    /**
     * Today's cancelled orders — getActiveOrders() excludes CANCELLED
     * entirely, so without this the partner app has no way to see an order
     * a customer cancelled.
     * GET /v1/orders/cancelled/today
     * Optional ?date=YYYY-MM-DD to fetch a specific date.
     */
    @GetMapping("/cancelled/today")
    public ResponseEntity<List<OrderResponse>> getCancelledToday(
            @RequestParam(required = false) String date) {
        LocalDate d = date != null ? LocalDate.parse(date) : LocalDate.now();
        List<OrderResponse> orders = orderService.getCancelledOrdersByDate(d);
        // Return codes (food coming back after pickup) go to the partner app only.
        Map<String, String> codes = orderService.returnOtps(d);
        orders.forEach(o -> o.setReturnOtp(codes.get(o.getOrderId())));
        return ResponseEntity.ok(orders);
    }

    /**
     * Update per-item kitchen status (NEW → READY → SERVED).
     * PATCH /v1/orders/{orderId}/items/{itemId}/status
     * Body: { "status": "READY" }
     */
    @PatchMapping("/{orderId}/items/{itemId}/status")
    public ResponseEntity<Map<String, Object>> updateItemStatus(
            @PathVariable String orderId,
            @PathVariable Long itemId,
            @RequestBody Map<String, String> body
    ) {
        String status = body.get("status");
        orderService.updateItemStatus(orderId, itemId, status);
        return ResponseEntity.ok(Map.of("orderId", orderId, "itemId", itemId, "itemStatus", status));
    }

    /**
     * Update special instructions on an existing order.
     * PATCH /v1/orders/{orderId}/instructions
     * Body: { "instructions": "no spice please" }
     */
    @PatchMapping("/{orderId}/instructions")
    public ResponseEntity<Map<String, String>> updateInstructions(
            @PathVariable String orderId,
            @RequestBody Map<String, String> body
    ) {
        String instructions = body.get("instructions");
        orderService.updateInstructions(orderId, instructions);
        return ResponseEntity.ok(Map.of("updated", orderId));
    }

    /**
     * Statuses the partner app may set manually through this endpoint.
     * Deliberately excludes ASSIGNED/ACCEPTED/PICKED_UP/DELIVERED — those
     * must only ever be set by the rider backend's real assignment/pickup/
     * delivery flow (POST /{orderId}/status), never pushed by staff tapping
     * a button here. A manual "Out for Delivery" button used to call this
     * endpoint with PICKED_UP, which left the order showing out-for-delivery
     * with no rider actually assigned — the UI button was removed too, but
     * this allowlist is the real enforcement in case anything else calls it.
     */
    private static final Set<OrderStatus> MANUALLY_SETTABLE_STATUSES = Set.of(
            OrderStatus.NEW, OrderStatus.PENDING, OrderStatus.PREPARING,
            OrderStatus.READY, OrderStatus.SERVED, OrderStatus.CANCELLED);

    @PatchMapping("/{orderId}/dine-in-status")
    public ResponseEntity<Map<String, String>> updateDineInStatus(
            @PathVariable String orderId,
            @RequestBody Map<String, String> body
    ) {
        OrderStatus status = OrderStatus.valueOf(body.get("status"));
        if (!MANUALLY_SETTABLE_STATUSES.contains(status)) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", status.name() + " can only be set by the rider backend, not manually"));
        }
        if (status == OrderStatus.CANCELLED) {
            try {
                orderService.cancelByRestaurant(orderId, body.get("reason"));
            } catch (IllegalStateException e) {
                return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
            }
        } else {
            try {
                orderService.updateStatus(orderId, status, null, null, null, OrderEvent.Actor.PARTNER, null);
            } catch (IllegalStateException e) {
                return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
            }
        }
        return ResponseEntity.ok(Map.of("updated", orderId, "status", status.name()));
    }

    private String phone(String authorization) {
        return authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
    }
}
