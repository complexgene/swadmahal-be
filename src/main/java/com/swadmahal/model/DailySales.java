package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One row per day — total revenue entered by staff at end of day.
 */
@Data
@Entity
@Table(name = "daily_sales", uniqueConstraints = @UniqueConstraint(columnNames = "entry_date"))
public class DailySales {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "revenue", nullable = false)
    private Double revenue;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    @Column(name = "submitted_by")
    private String submittedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
