package com.swadmahal.controller;

import com.swadmahal.dto.OrderResponse;
import com.swadmahal.dto.PlaceOrderRequest;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    // POST /v1/orders/create
    @PostMapping("/create")
    public ResponseEntity<Map<String, String>> placeOrder(@RequestBody PlaceOrderRequest request) {
        String orderId = orderService.placeOrder(request);
        return ResponseEntity.ok(Map.of("orderId", orderId));
    }

    // GET /v1/orders/user/{mobileNumber}
    @GetMapping("/user/{mobileNumber}")
    public ResponseEntity<List<OrderResponse>> getOrders(@PathVariable String mobileNumber) {
        return ResponseEntity.ok(orderService.getOrdersByMobile(mobileNumber));
    }

    // GET /v1/orders/{orderId}
    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable String orderId) {
        return ResponseEntity.ok(orderService.getOrder(orderId));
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
        orderService.updateStatus(orderId, status, riderId, riderName, riderPhone);
        return ResponseEntity.ok(Map.of("updated", orderId));
    }

    // ── Dine-in / Kitchen endpoints ──────────────────────────────────────────

    /**
     * Kitchen dashboard — all active orders (DINE_IN + ONLINE), oldest first.
     * Partner Flutter app polls this every few seconds.
     * GET /v1/orders/active
     */
    @GetMapping("/active")
    public ResponseEntity<List<OrderResponse>> getActiveOrders() {
        return ResponseEntity.ok(orderService.getActiveOrders());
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

    @PatchMapping("/{orderId}/dine-in-status")
    public ResponseEntity<Map<String, String>> updateDineInStatus(
            @PathVariable String orderId,
            @RequestBody Map<String, String> body
    ) {
        OrderStatus status = OrderStatus.valueOf(body.get("status"));
        orderService.updateStatus(orderId, status, null, null, null);
        return ResponseEntity.ok(Map.of("updated", orderId, "status", status.name()));
    }
}
