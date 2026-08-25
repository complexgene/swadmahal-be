package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One row per item per day — the quantity staff recorded for that day.
 */
@Data
@Entity
@Table(
    name = "stock_logs",
    uniqueConstraints = @UniqueConstraint(columnNames = {"stock_item_id", "entry_date"})
)
public class StockLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "stock_item_id", nullable = false)
    private StockItem stockItem;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "quantity", nullable = false)
    private Double quantity;

    @Column(name = "quantity_bought")
    private Double quantityBought; // how much was purchased/received that day (optional)

    @Column(name = "submitted_by")
    private String submittedBy;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    @CreationTimestamp
    @Column(name = "logged_at", nullable = false, updatable = false)
    private LocalDateTime loggedAt;
}
