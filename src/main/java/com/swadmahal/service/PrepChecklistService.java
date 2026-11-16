package com.swadmahal.service;

import com.swadmahal.model.PrepChecklistItem;
import com.swadmahal.model.PrepChecklistNote;
import com.swadmahal.model.PrepChecklistSlot;
import com.swadmahal.repository.PrepChecklistItemRepository;
import com.swadmahal.repository.PrepChecklistNoteRepository;
import com.swadmahal.repository.PrepChecklistSlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PrepChecklistService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final PrepChecklistItemRepository repo;
    private final PrepChecklistSlotRepository slotRepo;
    private final PrepChecklistNoteRepository noteRepo;

    public List<PrepChecklistItem> getChecklist() {
        return repo.findByActiveTrueOrderBySortOrderAsc();
    }

    @Transactional
    public PrepChecklistItem addTask(String name, LocalTime targetTime) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (targetTime == null) {
            throw new IllegalArgumentException("targetTime must not be null");
        }
        int nextOrder = repo.findByActiveTrueOrderBySortOrderAsc().stream()
                .mapToInt(PrepChecklistItem::getSortOrder)
                .max().orElse(-1) + 1;

        PrepChecklistItem item = new PrepChecklistItem();
        item.setName(name.trim());
        item.setSortOrder(nextOrder);
        item.setActive(true);
        PrepChecklistItem saved = repo.save(item);

        PrepChecklistSlot slot = new PrepChecklistSlot();
        slot.setItem(saved);
        slot.setTargetTime(targetTime);
        slotRepo.save(slot);
        saved.getSlots().add(slot);

        log.info("[PrepChecklist] Task added: {} \"{}\" target={}", saved.getId(), saved.getName(), targetTime);
        return saved;
    }

    @Transactional
    public PrepChecklistItem renameTask(Long id, String name) {
        PrepChecklistItem item = repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + id));
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        item.setName(name.trim());
        return repo.save(item);
    }

    /** Adds another checkable slot (target time) to an existing item — for tasks needing multiple check-ins a day. */
    @Transactional
    public PrepChecklistItem addSlot(Long itemId, LocalTime targetTime) {
        PrepChecklistItem item = repo.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + itemId));
        if (targetTime == null) {
            throw new IllegalArgumentException("targetTime must not be null");
        }
        PrepChecklistSlot slot = new PrepChecklistSlot();
        slot.setItem(item);
        slot.setTargetTime(targetTime);
        slotRepo.save(slot);
        item.getSlots().add(slot);
        log.info("[PrepChecklist] Slot added to \"{}\" target={}", item.getName(), targetTime);
        return item;
    }

    @Transactional
    public PrepChecklistItem setSlotTargetTime(Long slotId, LocalTime targetTime) {
        PrepChecklistSlot slot = slotRepo.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Slot not found: " + slotId));
        if (targetTime == null) {
            throw new IllegalArgumentException("targetTime must not be null");
        }
        slot.setTargetTime(targetTime);
        slotRepo.save(slot);
        return slot.getItem();
    }

    /** Removes a single slot — the item itself (and any other slots on it) stays. */
    @Transactional
    public PrepChecklistItem removeSlot(Long slotId) {
        PrepChecklistSlot slot = slotRepo.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Slot not found: " + slotId));
        PrepChecklistItem item = slot.getItem();
        if (item.getSlots().size() <= 1) {
            throw new IllegalArgumentException("Cannot remove the only slot on an item — remove the whole task instead");
        }
        item.getSlots().remove(slot);
        slotRepo.delete(slot);
        return item;
    }

    @Transactional
    public PrepChecklistItem reorderTask(Long id, int sortOrder) {
        PrepChecklistItem item = repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + id));
        item.setSortOrder(sortOrder);
        return repo.save(item);
    }

    @Transactional
    public void removeTask(Long id) {
        PrepChecklistItem item = repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + id));
        item.setActive(false);
        repo.save(item);
        log.info("[PrepChecklist] Task removed: {} \"{}\"", id, item.getName());
    }

    @Transactional
    public PrepChecklistSlot check(Long slotId, String note) {
        PrepChecklistSlot slot = slotRepo.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Slot not found: " + slotId));
        Instant now = Instant.now();
        slot.setCheckedAt(now);
        slot.setCheckedDate(now.atZone(IST).toLocalDate());
        PrepChecklistSlot saved = slotRepo.save(slot);

        if (note != null && !note.isBlank()) {
            PrepChecklistItem item = slot.getItem();
            PrepChecklistNote n = new PrepChecklistNote();
            n.setItemId(item.getId());
            n.setItemName(item.getName());
            n.setNote(note.trim());
            n.setDate(saved.getCheckedDate());
            n.setCreatedAt(now);
            noteRepo.save(n);
            log.info("[PrepChecklist] Note added for \"{}\": {}", item.getName(), note.trim());
        }
        return saved;
    }

    @Transactional
    public PrepChecklistSlot uncheck(Long slotId) {
        PrepChecklistSlot slot = slotRepo.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Slot not found: " + slotId));
        slot.setCheckedAt(null);
        slot.setCheckedDate(null);
        return slotRepo.save(slot);
    }

    public List<PrepChecklistNote> getNotes(String month) {
        YearMonth ym = (month == null || month.isBlank()) ? YearMonth.now() : YearMonth.parse(month);
        return noteRepo.findByDateBetweenOrderByCreatedAtDesc(
                ym.atDay(1), ym.atEndOfMonth());
    }
}
