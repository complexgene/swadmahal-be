package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, unique = true)
    private String orderId;

    @Column(name = "mobile_number", nullable = false)
    private String mobileNumber;

    @Column(name = "customer_name")
    private String customerName;

    // Restaurant / pickup info (provided at order creation)
    @Column(name = "restaurant_name")
    private String restaurantName;

    @Column(name = "restaurant_address")
    private String restaurantAddress;

    @Column(name = "pickup_latitude")
    private Double pickupLatitude;

    @Column(name = "pickup_longitude")
    private Double pickupLongitude;

    // Delivery coordinates (derived from delivery address if available)
    @Column(name = "delivery_latitude")
    private Double deliveryLatitude;

    @Column(name = "delivery_longitude")
    private Double deliveryLongitude;

    @Column(name = "order_amount", nullable = false)
    private Double orderAmount;

    @Column(name = "savings")
    private Double savings;

    /**
     * 4-digit codes for online orders. The rider must enter the pickup code
     * (shown only in the partner app) to mark the order picked up, and the
     * delivery code (shown only to the customer) to mark it delivered — the
     * rider backend checks both against these columns.
     */
    @Column(name = "pickup_otp", length = 4)
    private String pickupOtp;

    @Column(name = "delivery_otp", length = 4)
    private String deliveryOtp;

    /**
     * Made when an order is cancelled after the rider picked it up: staff
     * give it to the rider once the food is back, and only then can the rider
     * close the trip (shown in the partner app only).
     */
    @Column(name = "return_otp", length = 4)
    private String returnOtp;

    /** Who cancelled: CUSTOMER, RESTAURANT or NO_RIDER (no delivery partner took it). */
    @Column(name = "cancelled_by", length = 12)
    private String cancelledBy;

    /** Shown to the customer and in the partner app's Cancelled tab. */
    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    /** Invite points spent on this order (1 point = ₹1), already taken off orderAmount. */
    @Column(name = "points_redeemed")
    private Integer pointsRedeemed;

    /** First-order discount for a customer who joined with a friend's code, already taken off orderAmount. */
    @Column(name = "referral_discount")
    private Double referralDiscount;

    /** Free items on this order (freebies): their online price to the customer, and food cost (₹). */
    @Column(name = "freebie_value")
    private Double freebieValue;

    @Column(name = "freebie_cost")
    private Double freebieCost;

    /** What the promo code saved on this order: food discount or delivery waived (₹). */
    @Column(name = "promo_discount")
    private Double promoDiscount;

    /** The promo code actually applied to this order, if any — null if no code was used/valid. */
    @Column(name = "promo_code", length = 30)
    private String promoCode;

    /** Where the applied code came from: "PROMOBOT" for a Promobot code, null for a staff-made one. */
    @Column(name = "promo_source", length = 20)
    private String promoSource;

    @Column(name = "delivery_fee")
    private Double deliveryFee;

    /** What the customer pays for delivery (distance-based) — not the rider payout above. */
    @Column(name = "delivery_charge")
    private Double deliveryCharge;

    /** Packing charge the customer pays (online orders): Σ item packing × qty. */
    @Column(name = "packing_charge")
    private Double packingCharge;

    /** Platform fee the customer pays (online orders, flat per order). */
    @Column(name = "platform_fee")
    private Double platformFee;

    /** Delivery charge waived by a free-delivery promo (for the bill breakdown). */
    @Column(name = "delivery_charge_waived")
    private Double deliveryChargeWaived;

    /** Part of deliveryCharge that's the long-distance fee (small, far orders that would lose money). */
    @Column(name = "long_distance_fee")
    private Double longDistanceFee;

    /** Straight-line km from the outlet to the delivery address, rounded to 0.1. */
    @Column(name = "delivery_distance_km")
    private Double deliveryDistanceKm;

    @Column(name = "delivery_address", nullable = false, columnDefinition = "TEXT")
    private String deliveryAddress;

    @Column(name = "payment_method", nullable = false)
    private String paymentMethod;

    // Set only for paymentMethod = "Razorpay" — the gateway's own IDs, kept
    // for reconciliation against the Razorpay dashboard.
    @Column(name = "razorpay_order_id")
    private String razorpayOrderId;

    @Column(name = "razorpay_payment_id")
    private String razorpayPaymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = true, columnDefinition = "VARCHAR(20) DEFAULT 'ONLINE'")
    private OrderType orderType = OrderType.ONLINE;

    // For DINE_IN orders — which table scanned the QR (1–7)
    @Column(name = "table_number")
    private Integer tableNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_status", nullable = false)
    private OrderStatus orderStatus = OrderStatus.PENDING;

    // Rider assignment tracking
    @Column(name = "rider_id")
    private Long riderId;

    @Column(name = "rider_name")
    private String riderName;

    @Column(name = "rider_phone")
    private String riderPhone;

    /** Last rider who declined this order after it was given to them (shown to staff). */
    @Column(name = "previous_rider_name")
    private String previousRiderName;

    @Column(name = "rider_declined_at")
    private LocalDateTime riderDeclinedAt;

    // When broadcastToRiders should fire — orderDate + 30% of total prep time.
    // Null for dine-in orders, which never get broadcast to riders.
    @Column(name = "rider_broadcast_at")
    private LocalDateTime riderBroadcastAt;

    @Column(name = "rider_broadcast_sent", nullable = false)
    private boolean riderBroadcastSent = false;

    // When the kitchen moved this order into PREPARING — the prep-time countdown
    // on the customer tracking screen starts from here, not from orderDate, so
    // it matches when cooking actually began rather than when the order queued.
    @Column(name = "preparing_at")
    private LocalDateTime preparingAt;

    @Column(name = "assigned_at")
    private LocalDateTime assignedAt;

    @Column(name = "picked_up_at")
    private LocalDateTime pickedUpAt;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @CreationTimestamp
    @Column(name = "order_date", nullable = false, updatable = false)
    private LocalDateTime orderDate;

    @Column(name = "instructions", columnDefinition = "TEXT")
    private String instructions;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    private List<OrderItem> items;
}
