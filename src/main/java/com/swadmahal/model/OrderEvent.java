package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One thing that happened to an order — placed, status change, item ready,
 * instructions edited, handed to riders. Append-only: rows are never updated
 * or deleted, so the partner app's Audit tab can show exactly what happened
 * and who did it when an order goes wrong.
 */
@Data
@NoArgsConstructor
@Entity
@Table(name = "order_events", indexes = @Index(name = "idx_order_events_order_id", columnList = "order_id"))
public class OrderEvent {

    public enum Type { PLACED, STATUS, ITEM, INSTRUCTIONS, SENT_TO_RIDERS }

    /** Who caused it: the customer app, partner app staff, the rider backend, or the server itself. */
    public enum Actor { CUSTOMER, PARTNER, RIDER, SYSTEM }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 40)
    private String orderId;

    @Column(name = "event_at", nullable = false)
    private LocalDateTime at;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(name = "actor", nullable = false, length = 20)
    private Actor actor;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", length = 20)
    private String toStatus;

    @Column(name = "detail", length = 1000)
    private String detail;
}
