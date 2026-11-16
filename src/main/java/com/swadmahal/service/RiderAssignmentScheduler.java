package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Polls for orders whose delayed rider-broadcast time has arrived (30% of
 * prep time after placement) and hands them to swadmahal-rider. Polling
 * instead of a one-off delayed task so this survives app restarts and works
 * correctly if there's ever more than one backend instance.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiderAssignmentScheduler {

    private final OrderService orderService;

    @Scheduled(fixedRate = 15000)
    @SchedulerLock(
        name = "RiderAssignmentScheduler_processDueRiderBroadcasts",
        lockAtLeastFor = "PT5S",
        lockAtMostFor = "PT30S"
    )
    public void processDueRiderBroadcasts() {
        orderService.processDueRiderBroadcasts();
    }
}
