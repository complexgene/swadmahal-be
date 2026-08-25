package com.swadmahal.service;

import com.swadmahal.dto.OrderItemRequest;
import com.swadmahal.dto.OrderResponse;
import com.swadmahal.dto.PlaceOrderRequest;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderItem;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.repository.MenuItemRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final FcmService fcmService;
    private final MenuService menuService;
    private final MenuItemRepository menuItemRepo;

    @Value("${restaurant.name:Swadmahal}")
    private String defaultRestaurantName;

    @Value("${restaurant.address:Swadmahal, Kolkata}")
    private String defaultRestaurantAddress;

    @Value("${restaurant.pickup.latitude:22.89}")
    private Double defaultPickupLatitude;

    @Value("${restaurant.pickup.longitude:88.02}")
    private Double defaultPickupLongitude;

    @Transactional
    public String placeOrder(PlaceOrderRequest request) {
        String orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        OrderType orderType = request.getOrderType() != null ? request.getOrderType() : OrderType.ONLINE;
        boolean isDineIn = orderType == OrderType.DINE_IN;

        Order order = new Order();
        order.setOrderId(orderId);
        order.setOrderType(orderType);
        order.setMobileNumber(request.getMobileNumber() != null ? request.getMobileNumber() : "WALK-IN");
        order.setCustomerName(request.getCustomerName());
        order.setOrderAmount(request.getTotalAmount());
        order.setSavings(request.getSavings());
        order.setPaymentMethod(request.getPaymentMethod() != null ? request.getPaymentMethod() : (isDineIn ? "Pay at Counter" : "Cash on Delivery"));

        if (isDineIn) {
            order.setTableNumber(request.getTableNumber());
            order.setDeliveryAddress("Table " + request.getTableNumber());
            order.setOrderStatus(OrderStatus.NEW);
        } else {
            order.setDeliveryFee(request.getDeliveryFee() != null ? request.getDeliveryFee() : 30.0);
            order.setDeliveryAddress(request.getDeliveryAddress());
            order.setDeliveryLatitude(request.getDeliveryLatitude());
            order.setDeliveryLongitude(request.getDeliveryLongitude());
            order.setRestaurantName(request.getRestaurantName() != null ? request.getRestaurantName() : defaultRestaurantName);
            order.setRestaurantAddress(request.getRestaurantAddress() != null ? request.getRestaurantAddress() : defaultRestaurantAddress);
            order.setPickupLatitude(request.getPickupLatitude() != null ? request.getPickupLatitude() : defaultPickupLatitude);
            order.setPickupLongitude(request.getPickupLongitude() != null ? request.getPickupLongitude() : defaultPickupLongitude);
            order.setOrderStatus(OrderStatus.PENDING);
        }

        List<OrderItem> items = request.getItems().stream().map(req -> {
            OrderItem item = new OrderItem();
            item.setOrder(order);
            item.setProductId(req.getProductId());
            item.setProductName(req.getProductName());
            item.setQuantity(req.getQuantity());
            item.setItemStatus("NEW");
            item.setDeliveryType(req.getDeliveryType() != null && req.getDeliveryType().equals("PARCEL") ? "PARCEL" : "TABLE");

            // Use DB price if available — ignore client-supplied price to prevent tampering
            Integer dbPrice = menuService.effectivePrice(req.getProductId());
            double unitPrice = dbPrice != null ? dbPrice.doubleValue() : req.getUnitPrice();
            item.setUnitPrice(unitPrice);
            item.setTotalPrice(unitPrice * req.getQuantity());
            return item;
        }).collect(Collectors.toList());

        // Recalculate total from server-side prices (ignore client value)
        double serverTotal = items.stream().mapToDouble(OrderItem::getTotalPrice).sum();
        order.setOrderAmount(serverTotal);

        order.setInstructions(request.getInstructions());
        order.setItems(items);
        orderRepository.save(order);

        log.info("Order placed: {} for mobile: {}", orderId, request.getMobileNumber());

        // Push notification to partner app
        String notifTitle = isDineIn
                ? "🍽️ New Table Order — Table " + request.getTableNumber()
                : "📦 New Order — " + request.getCustomerName();
        String notifBody = items.size() + " item(s) · ₹" + (int) serverTotal
                + (isDineIn ? " · Table " + request.getTableNumber() : " · " + request.getMobileNumber());
        fcmService.sendToPartner(notifTitle, notifBody);

        return orderId;
    }

    public List<OrderResponse> getOrdersByMobile(String mobileNumber) {
        return orderRepository.findByMobileNumberOrderByOrderDateDesc(mobileNumber)
                .stream()
                .map(OrderResponse::from)
                .collect(Collectors.toList());
    }

    public OrderResponse getOrder(String orderId) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        return OrderResponse.from(order);
    }

    @Transactional
    public OrderItem updateItemStatus(String orderId, Long itemId, String status) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        OrderItem item = order.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
        if (!Set.of("NEW", "READY", "SERVED").contains(status))
            throw new IllegalArgumentException("Invalid item status: " + status);
        item.setItemStatus(status);
        orderRepository.save(order);
        log.info("[Order] Item {} in order {} → {}", itemId, orderId, status);
        return item;
    }

    // Kitchen dashboard — all active orders (dine-in + online), oldest first
    public List<OrderResponse> getActiveOrders() {
        return orderRepository.findActiveOrders()
                .stream()
                .map(o -> OrderResponse.from(o, computePrepTime(o)))
                .collect(Collectors.toList());
    }

    // Active dine-in orders only
    public List<OrderResponse> getActiveDineInOrders() {
        return orderRepository.findActiveOrdersByType(OrderType.DINE_IN)
                .stream()
                .map(o -> OrderResponse.from(o, computePrepTime(o)))
                .collect(Collectors.toList());
    }

    // Today's orders for a specific table
    public List<OrderResponse> getTableOrders(Integer tableNumber) {
        return orderRepository.findTodayOrdersByTable(tableNumber)
                .stream()
                .map(o -> OrderResponse.from(o, computePrepTime(o)))
                .collect(Collectors.toList());
    }

    public List<OrderResponse> getServedOrdersByDate(LocalDate date) {
        Set<OrderStatus> terminal = Set.of(OrderStatus.SERVED, OrderStatus.DELIVERED);
        return orderRepository.findByDate(date)
                .stream()
                .filter(o -> terminal.contains(o.getOrderStatus()))
                .sorted((a, b) -> b.getOrderDate().compareTo(a.getOrderDate()))
                .map(o -> OrderResponse.from(o, 0))
                .collect(Collectors.toList());
    }

    /** Sums (prepTimeMinutes * quantity) for all items in the order. Defaults to 10 min per item if not found. */
    private int computePrepTime(Order order) {
        if (order.getItems() == null) return 0;
        return order.getItems().stream().mapToInt(item -> {
            int prep = menuItemRepo.findById(item.getProductId())
                    .map(m -> m.getPrepTimeMinutes() != null ? m.getPrepTimeMinutes() : 10)
                    .orElse(10);
            return prep * item.getQuantity();
        }).sum();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateStatus(String orderId, OrderStatus status, Long riderId, String riderName, String riderPhone) {
        int rows = orderRepository.updateStatusDirect(orderId, status.name(), riderId, riderName, riderPhone, LocalDateTime.now());
        if (rows == 0) throw new IllegalArgumentException("Order not found: " + orderId);
        log.info("Order {} status updated to {}", orderId, status);
    }

    @Transactional
    public void updateInstructions(String orderId, String instructions) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        order.setInstructions(instructions);
        orderRepository.save(order);
        log.info("Order {} instructions updated", orderId);
    }
}
