package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The profit floor depends on who is ordering: first order, early orders, regulars. */
class ProfitFloorStageTest {

    /** Defaults: first order may lose ₹40 (up to 50% off), early orders break even, regulars keep 15%, 40% cap. */
    static ProfitFloor floor() {
        return new ProfitFloor(null, null) {
            @Override
            public Policy policy() {
                return new Policy(-40, 0, 3, 15, 50, true);
            }

            @Override
            public Settings settings() {
                return new Settings(30, 40, 10, 40);
            }
        };
    }

    @Test
    void eachKindOfCustomerHasItsOwnFloor() {
        ProfitFloor f = floor();
        assertEquals(-40, f.floorFor(ProfitFloor.Stage.FIRST, 300));
        assertEquals(0, f.floorFor(ProfitFloor.Stage.GROWING, 300));
        assertEquals(45, f.floorFor(ProfitFloor.Stage.REGULAR, 300), 1e-9);
        assertEquals(50, f.capFor(ProfitFloor.Stage.FIRST));
        assertEquals(40, f.capFor(ProfitFloor.Stage.REGULAR));
    }

    @Test
    void firstOrderGetsWelcomeRoomRegularsKeepZomatoParity() {
        ProfitFloor f = floor();
        // ₹199 of food, 65% margin (₹129.35), ₹15 of rider pay not covered by the delivery charge.
        double sales = 199, margin = 129.35, gap = 15;
        // First order: min(129.35 − 15 + 40, 50% × 199 − 15) = min(154.35, 84.5) → 84.5 (the % cap decides).
        assertEquals(84.5, f.limit(sales, margin, gap, ProfitFloor.Stage.FIRST), 1e-9);
        // Early order: min(114.35, 64.6) → 64.6.
        assertEquals(64.6, f.limit(sales, margin, gap, ProfitFloor.Stage.GROWING), 1e-9);
        // Regular: min(129.35 − 15 − 29.85, 64.6) = 64.6 here too — the 40% cap is tighter than the 15% floor.
        assertEquals(64.6, f.limit(sales, margin, gap, ProfitFloor.Stage.REGULAR), 1e-9);
    }

    @Test
    void lowMarginOrdersAreHeldByTheFloorNotTheCap() {
        ProfitFloor f = floor();
        // ₹199 of food at only 30% margin (₹59.7), ₹30 delivery cost.
        double sales = 199, margin = 59.7, gap = 30;
        // Regular keeps 15% (₹29.85): 59.7 − 30 − 29.85 = −0.15 → nothing off.
        assertTrue(f.limit(sales, margin, gap, ProfitFloor.Stage.REGULAR) <= 0);
        // Early order breaks even: 29.7 off.
        assertEquals(29.7, f.limit(sales, margin, gap, ProfitFloor.Stage.GROWING), 1e-9);
        // First order may lose ₹40: min(69.7, 69.5) → 69.5.
        assertEquals(69.5, f.limit(sales, margin, gap, ProfitFloor.Stage.FIRST), 1e-9);
    }
}
