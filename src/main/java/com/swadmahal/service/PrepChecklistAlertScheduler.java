package com.swadmahal.service;

import com.swadmahal.model.PrepChecklistItem;
import com.swadmahal.model.PrepChecklistSlot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Two schedules for the prep-checklist feature. Both operate per-slot, not
 * per-item — an item with multiple target times (e.g. a Biriyani batch at
 * 1 PM and another at 5 PM) is tracked as two independent slots, each
 * checked off on its own.
 *
 *  - From 12:00 PM IST onward, every 30 minutes: flags any slot whose own
 *    target time has just passed and still isn't checked off today — a
 *    1 PM slot gets flagged within ~30 min of 1 PM, not held until evening.
 *    Nothing before noon, since the kitchen's own morning routine covers
 *    that window.
 *
 *  - From 6:00 PM IST onward, every 30 minutes: re-alerts on ANY slot still
 *    unchecked for today (regardless of its own target time) — a single
 *    dismiss/tap doesn't silence it for good, only actually completing the
 *    tasks does, since the next run re-sends if anything is still pending.
 *    The message also calls out which of those are now past their target
 *    time, so the evening nag distinguishes "simply not done yet" from
 *    "actually late."
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PrepChecklistAlertScheduler {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalTime DELAY_CHECK_START = LocalTime.of(12, 0);
    private static final LocalTime ALERT_START = LocalTime.of(18, 0);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("h:mm a");

    private final PrepChecklistService prepChecklistService;
    private final FcmService fcmService;

    /** A slot alongside its parent item, for labeling in alert text. */
    private record SlotWithItem(PrepChecklistSlot slot, PrepChecklistItem item) {}

    /**
     * The half-hourly prep reminders are paused (the partner app's Status tab
     * is hidden too). Set prep.alerts.enabled=true (env PREP_ALERTS_ENABLED) to resume.
     */
    @org.springframework.beans.factory.annotation.Value("${prep.alerts.enabled:false}")
    private boolean alertsEnabled;

    private List<SlotWithItem> allSlots() {
        return prepChecklistService.getChecklist().stream()
                .flatMap(item -> item.getSlots().stream().map(slot -> new SlotWithItem(slot, item)))
                .collect(Collectors.toList());
    }

    /** "Biriyani" if it's the item's only slot, "Biriyani (1:00 PM)" if the item has multiple. */
    private String label(SlotWithItem sw) {
        if (sw.item().getSlots().size() <= 1) return sw.item().getName();
        return sw.item().getName() + " (" + sw.slot().getTargetTime().format(TIME_FMT) + ")";
    }

    @Scheduled(cron = "0 0/30 * * * *", zone = "Asia/Kolkata")
    @SchedulerLock(
        name = "PrepChecklistAlertScheduler_delayCheck",
        lockAtLeastFor = "PT55S",
        lockAtMostFor = "PT2M"
    )
    public void checkAndAlertIfDelayed() {
        if (!alertsEnabled) return;
        ZonedDateTime now = ZonedDateTime.now(IST);
        if (now.toLocalTime().isBefore(DELAY_CHECK_START)) return;

        LocalDate today = now.toLocalDate();
        LocalTime nowTime = now.toLocalTime();

        List<SlotWithItem> delayed = allSlots().stream()
                .filter(sw -> !today.equals(sw.slot().getCheckedDate()))
                .filter(sw -> !sw.slot().getTargetTime().isAfter(nowTime))
                .collect(Collectors.toList());

        if (delayed.isEmpty()) return;

        log.info("[PrepChecklist] {} slot(s) past their target time — alerting", delayed.size());
        String names = delayed.stream().map(this::label).collect(Collectors.joining(", "));
        String body = delayed.size() == 1
                ? names + " was due by now and isn't done"
                : delayed.size() + " tasks are running late: " + names;

        fcmService.sendReminderToPartner("⏰ Prep delayed", body);
    }

    @Scheduled(cron = "0 0/30 * * * *", zone = "Asia/Kolkata")
    @SchedulerLock(
        name = "PrepChecklistAlertScheduler_pendingCheck",
        lockAtLeastFor = "PT55S",
        lockAtMostFor = "PT2M"
    )
    public void checkAndAlertIfPending() {
        if (!alertsEnabled) return;
        ZonedDateTime now = ZonedDateTime.now(IST);
        if (now.toLocalTime().isBefore(ALERT_START)) return;

        LocalDate today = now.toLocalDate();
        LocalTime nowTime = now.toLocalTime();
        List<SlotWithItem> pending = allSlots().stream()
                .filter(sw -> !today.equals(sw.slot().getCheckedDate()))
                .collect(Collectors.toList());

        if (pending.isEmpty()) return;

        long lateCount = pending.stream()
                .filter(sw -> !sw.slot().getTargetTime().isAfter(nowTime))
                .count();

        log.info("[PrepChecklist] {} slot(s) still pending after 6 PM ({} past target) — re-alerting",
                pending.size(), lateCount);
        String names = pending.stream().map(this::label).collect(Collectors.joining(", "));
        String lateSuffix = lateCount > 0 ? " (" + lateCount + " past their target time)" : "";
        String body = pending.size() == 1
                ? names + " is still pending" + lateSuffix
                : pending.size() + " tasks still pending" + lateSuffix + ": " + names;

        fcmService.sendReminderToPartner("⚠️ Prep checklist incomplete", body);
    }
}
