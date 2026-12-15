package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "audit_purchases")
public class AuditPurchase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "item_name", nullable = false)
    private String itemName;

    @Column(name = "amount", nullable = false)
    private Double amount;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    /**
     * false = bought on credit, still owed to the seller. null on rows made
     * before this column existed — those count as paid.
     */
    @Column(name = "paid")
    private Boolean paid;

    /** Date the due was cleared (set when a due purchase is marked paid). */
    @Column(name = "paid_on")
    private LocalDate paidOn;

    public boolean isPaidOrLegacy() {
        return paid == null || paid;
    }

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
