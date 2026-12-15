package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One line of the nightly closing checklist (partner app Kitchen banner).
 * Ticked per business day: checkedDate is the business day it was last ticked.
 */
@Data
@Entity
@Table(name = "closing_tasks")
public class ClosingTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @Column(name = "active", nullable = false)
    private Boolean active = true;

    @Column(name = "checked_date")
    private LocalDate checkedDate;

    @Column(name = "checked_at")
    private Instant checkedAt;
}
