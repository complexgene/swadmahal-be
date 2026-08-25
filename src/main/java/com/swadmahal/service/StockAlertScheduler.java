package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Runs every morning at 7:00 AM IST.
 * Checks yesterday's stock entries, finds items below their threshold,
 * and sends one SMS to the configured recipient with the full list.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StockAlertScheduler {

    private final StockService stockService;

    @Scheduled(cron = "0 0 7 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(
        name = "StockAlertScheduler_morningAlert",
        lockAtLeastFor = "PT55S",
        lockAtMostFor = "PT2M"
    )
    public void sendMorningAlert() {
        log.info("[Scheduler] 7 AM stock threshold check running");
        stockService.runMorningAlert();
    }
}
