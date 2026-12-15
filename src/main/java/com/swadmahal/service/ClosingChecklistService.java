package com.swadmahal.service;

import com.swadmahal.model.ClosingTask;
import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.ClosingTaskRepository;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

/**
 * Nightly closing checklist: ordering for tomorrow + locking up.
 *
 * Business day = IST date of (now − 4 h), so ticking at 12:30 AM still counts
 * for the night before. From the reminder time (default 10:30 PM) the list is
 * "due": the partner app shows a banner and every 15 min all partner phones get
 * a push listing what's still unticked — until everything is ticked, or 2 AM.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClosingChecklistService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalTime DEFAULT_TIME = LocalTime.of(22, 30);
    /** Pushes stop at this time on the night (the banner stays until 4 AM). */
    private static final LocalTime PUSH_UNTIL = LocalTime.of(2, 0);

    private static final List<String> DEFAULT_TASKS = List.of(
            "Anaj Bajar er jonno ki lagbe",
            "Chicken Order",
            "Cold Drinks sob rokomer ache kina fridge e",
            "Gari gulo dhokano",
            "Upor ta chabi deoa",
            "Dudh doi order deoa");

    private final ClosingTaskRepository repo;
    private final MenuConfigRepository menuConfigRepo;
    private final FcmService fcmService;

    /** Seed the owner's list the first time (table empty). */
    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        if (repo.count() > 0) return;
        int i = 0;
        for (String name : DEFAULT_TASKS) {
            ClosingTask t = new ClosingTask();
            t.setName(name);
            t.setSortOrder(i++);
            repo.save(t);
        }
        log.info("[Closing] Seeded {} closing tasks", DEFAULT_TASKS.size());
    }

    public static LocalDate businessDay(ZonedDateTime nowIst) {
        return nowIst.minusHours(4).toLocalDate();
    }

    private MenuConfig cfg() {
        return menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
    }

    public boolean enabled() {
        Boolean e = cfg().getClosingReminderEnabled();
        return e == null || e;
    }

    public LocalTime reminderTime() {
        String t = cfg().getClosingReminderTime();
        try {
            return t == null || t.isBlank() ? DEFAULT_TIME : LocalTime.parse(t);
        } catch (Exception e) {
            return DEFAULT_TIME;
        }
    }

    /** Due from the reminder time on the business day until 4 AM next morning. */
    public boolean isDue(ZonedDateTime nowIst) {
        LocalDate day = businessDay(nowIst);
        ZonedDateTime from = day.atTime(reminderTime()).atZone(IST);
        // A reminder time after midnight (e.g. 00:30) belongs to the next calendar date.
        if (reminderTime().isBefore(LocalTime.of(4, 0))) from = from.plusDays(1);
        return enabled() && !nowIst.isBefore(from);
    }

    public Map<String, Object> state() {
        ZonedDateTime now = ZonedDateTime.now(IST);
        LocalDate day = businessDay(now);
        List<Map<String, Object>> tasks = new ArrayList<>();
        int done = 0;
        for (ClosingTask t : repo.findByActiveTrueOrderBySortOrderAscIdAsc()) {
            boolean checked = day.equals(t.getCheckedDate());
            if (checked) done++;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId());
            m.put("name", t.getName());
            m.put("checked", checked);
            m.put("checkedAt", checked && t.getCheckedAt() != null ? t.getCheckedAt().toString() : null);
            tasks.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("enabled", enabled());
        res.put("reminderTime", reminderTime().toString());
        res.put("businessDay", day.toString());
        res.put("due", isDue(now));
        res.put("done", done);
        res.put("total", tasks.size());
        res.put("tasks", tasks);
        return res;
    }

    public void setChecked(Long id, boolean checked) {
        ClosingTask t = repo.findById(id).orElseThrow(() -> new IllegalArgumentException("Task not found"));
        if (checked) {
            t.setCheckedDate(businessDay(ZonedDateTime.now(IST)));
            t.setCheckedAt(Instant.now());
        } else {
            t.setCheckedDate(null);
            t.setCheckedAt(null);
        }
        repo.save(t);
    }

    public ClosingTask add(String name) {
        ClosingTask t = new ClosingTask();
        t.setName(name.trim());
        t.setSortOrder(repo.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                .mapToInt(ClosingTask::getSortOrder).max().orElse(-1) + 1);
        return repo.save(t);
    }

    public void remove(Long id) {
        repo.findById(id).ifPresent(t -> {
            t.setActive(false);
            repo.save(t);
        });
    }

    public void updateSettings(Boolean enabled, String time) {
        MenuConfig c = menuConfigRepo.findById(1).orElseGet(() -> menuConfigRepo.save(new MenuConfig()));
        if (enabled != null) c.setClosingReminderEnabled(enabled);
        if (time != null) c.setClosingReminderTime(LocalTime.parse(time).toString());
        menuConfigRepo.save(c);
    }

    /** Every 15 min: push the unticked tasks while the checklist is due (until 2 AM). */
    @Scheduled(cron = "0 0/15 * * * *", zone = "Asia/Kolkata")
    public void remind() {
        ZonedDateTime now = ZonedDateTime.now(IST);
        if (!isDue(now)) return;
        LocalTime t = now.toLocalTime();
        if (t.isAfter(PUSH_UNTIL) && t.isBefore(LocalTime.of(4, 0))) return;
        LocalDate day = businessDay(now);
        List<String> pending = repo.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                .filter(x -> !day.equals(x.getCheckedDate()))
                .map(ClosingTask::getName)
                .toList();
        if (pending.isEmpty()) return;
        String body = String.join("\n", pending.stream().map(n -> "• " + n).toList());
        fcmService.sendReminderToPartner("🔔 Closing checklist — " + pending.size() + " baki", body);
        log.info("[Closing] Reminder sent, {} pending", pending.size());
    }
}
