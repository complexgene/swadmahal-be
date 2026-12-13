package com.swadmahal.filter;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SettingsChangeAlertFilterTest {

    @Test
    void describesWatchedSettings() {
        assertEquals("Delivery charge turned OFF · free 2 km, ₹5/km after",
                SettingsChangeAlertFilter.describe("/delivery/settings", "PATCH",
                        Map.of("enabled", false, "freeKm", 2.0, "perKmRate", 5)));
        assertEquals("Outlet set to CLOSED (forced)",
                SettingsChangeAlertFilter.describe("/outlet/settings", "PATCH", Map.of("mode", "CLOSED")));
        assertEquals("Outlet · opens at 10:30 AM",
                SettingsChangeAlertFilter.describe("/outlet/settings", "PATCH", Map.of("openTime", "10:30")));
        assertEquals("Outlet · closes at 11:00 PM",
                SettingsChangeAlertFilter.describe("/outlet/settings", "PATCH", Map.of("closeTime", "23:00")));
        assertEquals("Order notifications PAUSED for 30 min",
                SettingsChangeAlertFilter.describe("/menu/config/pause-notifications", "POST", Map.of("minutes", 30)));
        assertEquals("Announcement ON: \"Closed today for Durga Puja\"",
                SettingsChangeAlertFilter.describe("/menu/config/announcement", "POST",
                        Map.of("enabled", true, "text", "Closed today for Durga Puja")));
        assertEquals("Promo code #7 turned OFF",
                SettingsChangeAlertFilter.describe("/promo-codes/7", "PATCH", Map.of("active", false)));
        assertEquals("Promo code created: SAVE20 · 20% up to ₹60",
                SettingsChangeAlertFilter.describe("/promo-codes", "POST", Map.of("code", "SAVE20", "discountPercent", 20, "capRupees", 60)));
    }

    @Test
    void ignoresEverythingElse() {
        assertNull(SettingsChangeAlertFilter.describe("/promo-codes/validate", "POST", Map.of()));
        assertNull(SettingsChangeAlertFilter.describe("/orders", "POST", Map.of()));
        assertNull(SettingsChangeAlertFilter.describe("/menu/out-of-stock/5", "POST", Map.of()));
    }
}
