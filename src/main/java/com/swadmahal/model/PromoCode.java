package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * A redeemable discount code (e.g. "FIRST50"). Extensible so adding the
 * next promo is just inserting a row from the partner app's Settings tab,
 * not writing new Java — the first-order-only 50% discount is modeled as
 * one row here (firstOrderOnly = true), not special-cased in code.
 */
@Data
@Entity
@Table(name = "promo_codes")
public class PromoCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(name = "discount_percent", nullable = false)
    private Integer discountPercent;

    @Column(name = "cap_rupees", nullable = false)
    private Integer capRupees;

    @Column(name = "min_order_value", nullable = false)
    private Integer minOrderValue;

    /** If true, only redeemable on a mobile number's very first ONLINE order (the existing FIRST50 behavior). */
    @Column(name = "first_order_only", nullable = false)
    private Boolean firstOrderOnly = false;

    /**
     * Free-delivery code: waives the order's delivery charge instead of
     * discounting the items — up to capRupees when that's above 0, otherwise
     * all of it. discountPercent is ignored for these codes.
     */
    @Column(name = "free_delivery", nullable = false, columnDefinition = "BIT(1) DEFAULT 0")
    private Boolean freeDelivery = false;

    /**
     * Personal code (Promobot): only this phone can use it. Null = a public
     * code anyone can use. Personal codes never appear in public lists.
     */
    @Column(name = "phone", length = 15)
    private String phone;

    /** Null = never expires. */
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    /** How many (non-cancelled) orders may use the code; null = unlimited. Promobot codes: 1. */
    @Column(name = "max_uses")
    private Integer maxUses;

    /** "PROMOBOT" for codes Promobot issued; null for codes staff made. */
    @Column(name = "source", length = 16)
    private String source;

    /** Which Promobot rule issued it (CART_LEFT, LAPSED, SECOND_ORDER). */
    @Column(name = "rule_key", length = 64)
    private String ruleKey;

    /**
     * Outlet-only code (AI offers): the discount and the minimum count only
     * that outlet's items in the cart. Null = the whole cart.
     */
    @Column(name = "outlet_id", length = 32)
    private String outletId;

    /**
     * Launch / welcome offer (a customer's first order at that outlet): it may
     * go below the dine-in floor — acquisition spend, capped by the offer budget.
     */
    @Column(name = "floor_exempt", nullable = false, columnDefinition = "BIT(1) DEFAULT 0")
    private Boolean floorExempt = false;

    /**
     * New-customer code: usable only while the customer has made at most this
     * many app orders before (4 = their first 5 app orders). Null = anyone.
     */
    @Column(name = "max_prior_orders")
    private Integer maxPriorOrders;
    /**
     * Times of day (IST) the code works, e.g. "12:00-15:00,19:30-22:30" for
     * lunch and dinner. Null = all day.
     */
    @Column(name = "active_hours", length = 60)
    private String activeHours;
    /** Staff can pause a code without deleting it — kept for its redemption history. */
    @Column(nullable = false)
    private Boolean active = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
