package com.swadmahal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * One checkable daily occurrence of a prep-checklist item. An item with a
 * single target time has exactly one slot; an item needing multiple
 * check-ins a day (e.g. a Biriyani batch at 1 PM and another at 5 PM) has
 * one slot per target time — each checked independently, each resetting to
 * unchecked the next day on its own.
 */
@Data
@Entity
@Table(name = "prep_checklist_slots")
public class PrepChecklistSlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "item_id", nullable = false)
    @JsonIgnore
    private PrepChecklistItem item;

    /**
     * Daily target completion time (Asia/Kolkata wall-clock, e.g. 17:00) —
     * required for every slot (enforced in the service/API layer).
     */
    @Column(name = "target_time", nullable = false)
    private LocalTime targetTime;

    /**
     * When this slot was last checked off, as an absolute instant (UTC) —
     * converted to Asia/Kolkata only at display time so the stored value
     * never depends on the server JVM's timezone (which runs UTC).
     */
    @Column(name = "checked_at")
    private Instant checkedAt;

    /**
     * The calendar date (Asia/Kolkata) the above checkedAt falls on — lets
     * "is this slot checked off today" be a simple date comparison instead
     * of redoing the UTC→IST conversion and date math on every poll.
     */
    @Column(name = "checked_date")
    private LocalDate checkedDate;
}
