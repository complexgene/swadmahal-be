package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One manual sales entry for a day — e.g. a Zomato payout, a Swiggy payout,
 * local cash sales, a second Zomato account, etc. Multiple rows can exist
 * for the same entry_date, each with its own source label, so staff can
 * track where each figure came from instead of one combined total.
 */
@Data
@Entity
@Table(name = "daily_sales")
public class DailySales {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "revenue", nullable = false)
    private Double revenue;

    /** Short label for where this sales figure came from, e.g. "Zomato #1", "Swiggy", "Local Cash". */
    @Column(name = "source")
    private String source;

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
