package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;

/**
 * An optional note attached when a prep-checklist task is checked off (e.g.
 * "we have a stock of 20 plates" when marking Momos done ahead of its target
 * time). Kept as its own append-only log — not a field on PrepChecklistItem
 * itself — since a single item gets checked/unchecked repeatedly across
 * different days and the Notes tab needs the full dated history, not just
 * whatever was typed most recently.
 */
@Data
@Entity
@Table(name = "prep_checklist_notes")
public class PrepChecklistNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    /** Snapshotted so the note still reads correctly even if the item is later renamed/removed. */
    @Column(name = "item_name", nullable = false, length = 500)
    private String itemName;

    @Column(nullable = false, length = 1000)
    private String note;

    /** Asia/Kolkata calendar date this note belongs to — matches PrepChecklistItem.checkedDate. */
    @Column(nullable = false)
    private LocalDate date;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
