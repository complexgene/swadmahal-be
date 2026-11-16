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

    /** Staff can pause a code without deleting it — kept for its redemption history. */
    @Column(nullable = false)
    private Boolean active = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
