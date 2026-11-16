package com.swadmahal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A daily kitchen-prep checklist task (e.g. "Biriyani", "আলু ডিম্ সেদ্ধ",
 * "টেবিল পরিষ্কার করা") — not tied to any MenuItem, since most of these are
 * prep steps or whole-dish batches ("if Biriyani is ready, all its variations
 * are covered"), not individual menu entries with their own price/category.
 * Staff manage the task list itself (add/edit/remove/reorder) from the
 * Status tab's Manage sub-tab; the Checklist sub-tab is just check-off.
 *
 * Each item has one or more {@link PrepChecklistSlot}s — one target time and
 * checked state per slot — so an item needing multiple check-ins a day (a
 * batch at 1 PM and another at 5 PM) is still one item, just with two slots
 * checked independently.
 */
@Data
@Entity
@Table(name = "prep_checklist_items")
public class PrepChecklistItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 500)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @Column(nullable = false)
    private Boolean active = true;

    @JsonIgnore
    @OneToMany(mappedBy = "item", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<PrepChecklistSlot> slots = new ArrayList<>();

    /** Slots ordered by target time, for stable display regardless of creation order. */
    public List<PrepChecklistSlot> getSlotsSorted() {
        return slots.stream()
                .sorted(Comparator.comparing(PrepChecklistSlot::getTargetTime))
                .toList();
    }
}
