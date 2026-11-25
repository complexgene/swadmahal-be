package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One movement of a customer's invite points (1 point = ₹1). Append-only;
 * the balance is worked out from these rows, oldest points spent first and
 * unspent points lapsing at {@code expiresAt}. {@code dedupeKey} makes each
 * award / redemption / refund happen at most once ("EARN:<friend phone>",
 * "REDEEM:<order>", "REFUND:<order>").
 */
@Data
@NoArgsConstructor
@Entity
@Table(name = "points_ledger", indexes = @Index(name = "idx_points_phone", columnList = "phone"))
public class PointsEntry {

    public enum Type {
        /** A friend who joined with this customer's code got their first order delivered. */
        EARN,
        /** Spent on an order. */
        REDEEM,
        /** Given back because the order they were spent on was cancelled. */
        REFUND
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "phone", nullable = false, length = 15)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 10)
    private Type type;

    /** Positive for EARN/REFUND, negative for REDEEM. */
    @Column(name = "points", nullable = false)
    private int points;

    @Column(name = "order_id", length = 40)
    private String orderId;

    @Column(name = "friend_phone", length = 15)
    private String friendPhone;

    @Column(name = "dedupe_key", nullable = false, unique = true, length = 64)
    private String dedupeKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** When unspent EARN/REFUND points lapse. */
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;
}
