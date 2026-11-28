package com.swadmahal.dto;

import com.swadmahal.model.OrderItem;
import com.swadmahal.model.OrderStatus;
import lombok.Data;

import java.time.format.DateTimeFormatter;
import java.util.List;
import com.swadmahal.model.Order;

@Data
public class OrderResponse {
    private String orderId;
    private String orderType;
    private Integer tableNumber;
    private Double orderAmount;
    private Double deliveryFee;
    private Double deliveryCharge;
    private Double deliveryDistanceKm;
    private String orderStatus;
    private String orderDate;
    private String customerName;
    private String customerPhone;
    private String deliveryAddress;
    private Double savings;
    private String promoCode;
    private String restaurantName;
    private String restaurantAddress;
    private String riderName;
    private String riderPhone;
    private String preparingAt;
    private String assignedAt;
    private String pickedUpAt;
    private String deliveredAt;
    private String instructions;
    private List<OrderItem> items;
    private Integer prepTimeMinutes;
    /** Only filled in for the partner app's active-orders list. */
    private String pickupOtp;
    /** Only filled in for the order's own customer (checked against their login). */
    private String deliveryOtp;
    /** Only filled in for the partner app's cancelled-orders list. */
    private String returnOtp;
    /** CUSTOMER, RESTAURANT or NO_RIDER — set on cancelled orders. */
    private String cancelledBy;
    private String cancelReason;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static OrderResponse from(Order order) {
        OrderResponse res = new OrderResponse();
        res.setOrderId(order.getOrderId());
        res.setOrderType(order.getOrderType() != null ? order.getOrderType().name() : null);
        res.setTableNumber(order.getTableNumber());
        res.setOrderAmount(order.getOrderAmount());
        res.setDeliveryFee(order.getDeliveryFee());
        res.setDeliveryCharge(order.getDeliveryCharge());
        res.setDeliveryDistanceKm(order.getDeliveryDistanceKm());
        res.setOrderStatus(order.getOrderStatus().name());
        res.setOrderDate(order.getOrderDate() != null ? order.getOrderDate().format(FORMATTER) : null);
        res.setCustomerName(order.getCustomerName());
        res.setCustomerPhone(order.getMobileNumber());
        res.setDeliveryAddress(order.getDeliveryAddress());
        res.setSavings(order.getSavings());
        res.setPromoCode(order.getPromoCode());
        res.setRestaurantName(order.getRestaurantName());
        res.setRestaurantAddress(order.getRestaurantAddress());
        res.setRiderName(order.getRiderName());
        res.setRiderPhone(order.getRiderPhone());
        res.setPreparingAt(order.getPreparingAt() != null ? order.getPreparingAt().format(FORMATTER) : null);
        res.setAssignedAt(order.getAssignedAt() != null ? order.getAssignedAt().format(FORMATTER) : null);
        res.setPickedUpAt(order.getPickedUpAt() != null ? order.getPickedUpAt().format(FORMATTER) : null);
        res.setDeliveredAt(order.getDeliveredAt() != null ? order.getDeliveredAt().format(FORMATTER) : null);
        res.setInstructions(order.getInstructions());
        res.setCancelledBy(order.getCancelledBy());
        res.setCancelReason(order.getCancelReason());
        res.setItems(order.getItems());
        return res;
    }

    public static OrderResponse from(Order order, int prepTimeMinutes) {
        OrderResponse res = from(order);
        res.setPrepTimeMinutes(prepTimeMinutes);
        return res;
    }
}
