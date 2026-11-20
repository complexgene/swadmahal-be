package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutletServiceTest {

    private MenuConfig cfg(String open, String close, String mode) {
        MenuConfig c = new MenuConfig();
        c.setOutletOpenTime(open);
        c.setOutletCloseTime(close);
        c.setOutletMode(mode);
        return c;
    }

    @Test
    void autoFollowsDailyHours() {
        MenuConfig c = cfg("11:30", "23:00", "AUTO");
        assertFalse(OutletService.isOpenAt(c, LocalTime.of(11, 29)));
        assertTrue(OutletService.isOpenAt(c, LocalTime.of(11, 30)));
        assertTrue(OutletService.isOpenAt(c, LocalTime.of(22, 59)));
        assertFalse(OutletService.isOpenAt(c, LocalTime.of(23, 0)));
        assertFalse(OutletService.isOpenAt(c, LocalTime.of(3, 0)));
    }

    @Test
    void hoursCanRunPastMidnight() {
        MenuConfig c = cfg("18:00", "02:00", "AUTO");
        assertTrue(OutletService.isOpenAt(c, LocalTime.of(23, 30)));
        assertTrue(OutletService.isOpenAt(c, LocalTime.of(1, 0)));
        assertFalse(OutletService.isOpenAt(c, LocalTime.of(12, 0)));
    }

    @Test
    void manualOverrideWins() {
        assertTrue(OutletService.isOpenAt(cfg("11:30", "23:00", "OPEN"), LocalTime.of(3, 0)));
        assertFalse(OutletService.isOpenAt(cfg("11:30", "23:00", "CLOSED"), LocalTime.of(15, 0)));
    }
}
