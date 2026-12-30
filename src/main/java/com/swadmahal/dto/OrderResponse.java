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
    // ── Bill breakdown ──
    /** Σ MRP × qty (before any discount). */
    private Double mrpTotal;
    /** Σ selling price × qty (after menu/item discounts, before promo). */
    private Double itemsTotal;
    /** mrpTotal − itemsTotal. */
    private Double itemDiscount;
    /** Promo % discount on food (not free delivery). */
    private Double promoDiscount;
    private Double referralDiscount;
    private Integer pointsRedeemed;
    private Double deliveryChargeWaived;
    private Double longDistanceFee;
    private Double packingCharge;
    private Double platformFee;
    /** What the customer pays: orderAmount + deliveryCharge + packingCharge + platformFee. */
    private Double totalPayable;
    private String paymentMethod;
    private String orderStatus;
    private String orderDate;
    private String customerName;
    private String customerPhone;
    private String deliveryAddress;
    private Double savings;
    private String promoCode;
    /** "PROMOBOT" when the code was made by Promobot (shown to staff only). */
    private String promoSource;
    private String restaurantName;
    private String restaurantAddress;
    private String riderName;
    private String riderPhone;
    /** The rider who last declined this order, and when — the partner app shows the swap. */
    private String previousRiderName;
    private String riderDeclinedAt;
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
    /** Nth order from this customer (online only) — "Priya's 1st order" on the partner tile. */
    private Integer customerOrderNumber;
    /** Placed with the store-review test login: not sent to riders, the kitchen shouldn't cook it. */
    private boolean testOrder;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static OrderResponse from(Order order) {
        OrderResponse res = new OrderResponse();
        res.setOrderId(order.getOrderId());
        res.setTestOrder("9999999999".equals(order.getMobileNumber()));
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
        res.setPromoSource(order.getPromoSource());
        res.setRestaurantName(order.getRestaurantName());
        res.setRestaurantAddress(order.getRestaurantAddress());
        res.setRiderName(order.getRiderName());
        res.setRiderPhone(order.getRiderPhone());
        res.setPreviousRiderName(order.getPreviousRiderName());
        res.setRiderDeclinedAt(order.getRiderDeclinedAt() != null ? order.getRiderDeclinedAt().format(FORMATTER) : null);
        res.setPreparingAt(order.getPreparingAt() != null ? order.getPreparingAt().format(FORMATTER) : null);
        res.setAssignedAt(order.getAssignedAt() != null ? order.getAssignedAt().format(FORMATTER) : null);
        res.setPickedUpAt(order.getPickedUpAt() != null ? order.getPickedUpAt().format(FORMATTER) : null);
        res.setDeliveredAt(order.getDeliveredAt() != null ? order.getDeliveredAt().format(FORMATTER) : null);
        res.setInstructions(order.getInstructions());
        res.setCancelledBy(order.getCancelledBy());
        res.setCancelReason(order.getCancelReason());
        res.setItems(order.getItems());
        res.setPaymentMethod(order.getPaymentMethod());
        double items = 0, mrp = 0;
        if (order.getItems() != null) {
            for (com.swadmahal.model.OrderItem i : order.getItems()) {
                double line = i.getTotalPrice() != null ? i.getTotalPrice() : 0;
                items += line;
                mrp += i.getUnitMrp() != null && i.getQuantity() != null ? i.getUnitMrp() * i.getQuantity() : line;
            }
        }
        double referral = order.getReferralDiscount() != null ? order.getReferralDiscount() : 0;
        int points = order.getPointsRedeemed() != null ? order.getPointsRedeemed() : 0;
        double amount = order.getOrderAmount() != null ? order.getOrderAmount() : 0;
        res.setMrpTotal(round(mrp));
        res.setItemsTotal(round(items));
        res.setItemDiscount(round(Math.max(0, mrp - items)));
        res.setPromoDiscount(round(Math.max(0, items - amount - referral - points)));
        res.setReferralDiscount(referral > 0 ? round(referral) : null);
        res.setPointsRedeemed(points > 0 ? points : null);
        res.setDeliveryChargeWaived(order.getDeliveryChargeWaived());
        res.setLongDistanceFee(order.getLongDistanceFee());
        res.setPackingCharge(order.getPackingCharge());
        res.setPlatformFee(order.getPlatformFee());
        res.setTotalPayable(round(amount
                + (order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0)
                + (order.getPackingCharge() != null ? order.getPackingCharge() : 0)
                + (order.getPlatformFee() != null ? order.getPlatformFee() : 0)));
        return res;
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public static OrderResponse from(Order order, int prepTimeMinutes) {
        OrderResponse res = from(order);
        res.setPrepTimeMinutes(prepTimeMinutes);
        return res;
    }
}
