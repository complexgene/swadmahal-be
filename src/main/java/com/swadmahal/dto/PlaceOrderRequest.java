package com.swadmahal.dto;

import com.swadmahal.model.OrderType;
import lombok.Data;

import java.util.List;

@Data
public class PlaceOrderRequest {
    private String mobileNumber;
    private String customerName;
    private List<OrderItemRequest> items;
    private Double totalAmount;
    private Double savings;
    private String paymentMethod;
    private String promoCode;
    /** Freebies the customer picked in the cart (one per outlet); checked server-side. */
    private List<Long> freebieIds;
    /** Invite points the customer wants to spend (needs their login token). */
    private Integer pointsToRedeem;
    /** Sent by apps that show the long-distance fee in the cart; older apps aren't charged it. */
    private Boolean showsLongDistanceFee;

    // Present only when paymentMethod = "Razorpay" — verified server-side
    // against razorpay.key-secret before the order is persisted.
    private String razorpayOrderId;
    private String razorpayPaymentId;
    private String razorpaySignature;

    // DINE_IN: set orderType + tableNumber; leave delivery fields null
    private OrderType orderType;   // defaults to ONLINE if absent
    private Integer tableNumber;   // required when orderType = DINE_IN

    // ONLINE delivery fields
    private Double deliveryFee;
    private String deliveryAddress;
    private Double deliveryLatitude;
    private Double deliveryLongitude;

    // Special instructions from customer
    private String instructions;

    // Restaurant / pickup info (ONLINE)
    private String restaurantName;
    private String restaurantAddress;
    private Double pickupLatitude;
    private Double pickupLongitude;
}
