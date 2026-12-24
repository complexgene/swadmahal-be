package com.swadmahal.controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiderTrackTest {

    @Test
    void etaFromDistance() {
        // ~1.11 km per 0.01° latitude
        double km = RiderTrackController.km(22.88, 88.02, 22.89, 88.02);
        assertTrue(km > 1.0 && km < 1.2);
        assertEquals(6, RiderTrackController.etaMinutes(km)); // 1.11*1.35/18*60 = 5.0 → ceil
        assertEquals(0, RiderTrackController.etaMinutes(0.05));
        assertEquals(1, RiderTrackController.etaMinutes(0.1));
    }
}
