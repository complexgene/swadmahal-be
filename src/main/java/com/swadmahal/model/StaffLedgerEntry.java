package com.swadmahal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A single dated entry against a staff member's salary for the month —
 * either money TAKEN (an advance paid out) or money DUE (extra owed on
 * top of the base monthly salary, e.g. a bonus or overtime).
 */
@Data
@Entity
@Table(name = "staff_ledger_entries")
public class StaffLedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "staff_id", nullable = false)
    private StaffMember staff;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false)
    private StaffLedgerEntryType entryType;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "amount", nullable = false)
    private Double amount;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
