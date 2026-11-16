package com.swadmahal.controller;

import com.swadmahal.model.PrepChecklistItem;
import com.swadmahal.model.PrepChecklistNote;
import com.swadmahal.model.PrepChecklistSlot;
import com.swadmahal.service.PrepChecklistService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * Daily kitchen-prep checklist (Status tab → Checklist / Manage sub-tabs in
 * the partner app). Tasks are free text ("Biriyani", "টেবিল পরিষ্কার করা")
 * managed by staff. Each task has one or more slots (target times); a task
 * needing multiple check-ins a day (batch at 1 PM, another at 5 PM) has one
 * slot per target time, each checked off independently. Checked state
 * auto-resets each day since it's keyed by date on the slot, not a plain
 * boolean.
 */
@RestController
@RequestMapping("/prep-checklist")
@RequiredArgsConstructor
public class PrepChecklistController {

    private final PrepChecklistService service;

    @GetMapping
    public ResponseEntity<List<PrepChecklistItem>> getChecklist() {
        return ResponseEntity.ok(service.getChecklist());
    }

    /**
     * POST /v1/prep-checklist
     * Body: { "name": "Biriyani", "targetTime": "17:00:00" }
     * Creates the task with its first slot.
     */
    @PostMapping
    public ResponseEntity<PrepChecklistItem> addTask(@RequestBody Map<String, String> body) {
        try {
            LocalTime targetTime = LocalTime.parse(body.get("targetTime"));
            return ResponseEntity.ok(service.addTask(body.get("name"), targetTime));
        } catch (IllegalArgumentException | DateTimeParseException | NullPointerException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<PrepChecklistItem> updateTask(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body) {
        try {
            PrepChecklistItem result = null;
            if (body.containsKey("name")) {
                result = service.renameTask(id, (String) body.get("name"));
            }
            if (body.containsKey("sortOrder")) {
                result = service.reorderTask(id, ((Number) body.get("sortOrder")).intValue());
            }
            if (result == null) return ResponseEntity.badRequest().build();
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> removeTask(@PathVariable Long id) {
        service.removeTask(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * POST /v1/prep-checklist/{itemId}/slots
     * Body: { "targetTime": "13:00:00" }
     * Adds another checkable target time to an existing task — for tasks
     * needing multiple check-ins a day.
     */
    @PostMapping("/{itemId}/slots")
    public ResponseEntity<PrepChecklistItem> addSlot(
            @PathVariable Long itemId,
            @RequestBody Map<String, String> body) {
        try {
            LocalTime targetTime = LocalTime.parse(body.get("targetTime"));
            return ResponseEntity.ok(service.addSlot(itemId, targetTime));
        } catch (IllegalArgumentException | DateTimeParseException | NullPointerException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * PATCH /v1/prep-checklist/slots/{slotId}
     * Body: { "targetTime": "17:30:00" }
     */
    @PatchMapping("/slots/{slotId}")
    public ResponseEntity<PrepChecklistItem> updateSlotTime(
            @PathVariable Long slotId,
            @RequestBody Map<String, String> body) {
        try {
            LocalTime targetTime = LocalTime.parse(body.get("targetTime"));
            return ResponseEntity.ok(service.setSlotTargetTime(slotId, targetTime));
        } catch (IllegalArgumentException | DateTimeParseException | NullPointerException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /** Removes a single slot — fails if it's the item's only slot (remove the task instead). */
    @DeleteMapping("/slots/{slotId}")
    public ResponseEntity<PrepChecklistItem> removeSlot(@PathVariable Long slotId) {
        try {
            return ResponseEntity.ok(service.removeSlot(slotId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * POST /v1/prep-checklist/slots/{slotId}/check
     * Body (optional): { "note": "we have a stock of 20 plates" }
     */
    @PostMapping("/slots/{slotId}/check")
    public ResponseEntity<PrepChecklistSlot> check(
            @PathVariable Long slotId,
            @RequestBody(required = false) Map<String, String> body) {
        String note = body != null ? body.get("note") : null;
        try {
            return ResponseEntity.ok(service.check(slotId, note));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/slots/{slotId}/check")
    public ResponseEntity<PrepChecklistSlot> uncheck(@PathVariable Long slotId) {
        return ResponseEntity.ok(service.uncheck(slotId));
    }

    /**
     * GET /v1/prep-checklist/notes?month=2026-11
     * Notes tab — every note left while checking off tasks this month,
     * newest first.
     */
    @GetMapping("/notes")
    public ResponseEntity<List<PrepChecklistNote>> getNotes(
            @RequestParam(required = false) String month) {
        return ResponseEntity.ok(service.getNotes(month));
    }
}
