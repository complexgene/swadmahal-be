package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OfferLadderTest {

    @Test
    void pricesEndInNine() {
        assertEquals(49, OfferLadder.nine(56.4));
        assertEquals(69, OfferLadder.nine(75));
        assertEquals(39, OfferLadder.nine(39.9));
        assertEquals(0, OfferLadder.nine(7));
    }

    @Test
    void ladderStartsAt149AndKeepsTheRules() {
        // Yum Veg: ~50% margin (cost = 40% of dine-in), ₹30 worst-case delivery cost, regulars keep 15%, 40% cap.
        List<OfferLadder.Rung> r = OfferLadder.rungs("yum-veg", 0.50, 30, 15, 40);
        // Steps are ₹199 / ₹299 / ₹499; ₹199 → min(99.5 − 30 − 29.85, 79.6 − 30) = 39.65 → ₹39.
        assertEquals("L:yum-veg:F199", r.get(0).ruleKey());
        assertEquals(39, r.get(0).cap());
        // Swadmahal: ~70% margin, so the 40% cap decides: ₹199 → 49.6 → ₹49, ₹499 → 169.6 → ₹169.
        List<OfferLadder.Rung> s = OfferLadder.rungs("swadmahal", 0.70, 30, 15, 40);
        assertEquals(199, s.get(0).minOrder());
        assertEquals(49, s.get(0).cap());
        assertTrue(s.stream().anyMatch(x -> x.percent() >= 100 && x.minOrder() == 499 && x.cap() == 169));
        assertTrue(s.size() <= 3, "at most three steps");
        for (List<OfferLadder.Rung> l : List.of(r, s)) {
            double ratio = l == r ? 0.50 : 0.70;
            for (OfferLadder.Rung x : l) {
                double v = x.minOrder();
                double off = x.percent() >= 100 ? x.cap() : Math.min(x.cap(), v * x.percent() / 100.0);
                assertTrue(v * ratio - 30 - off >= v * 0.15 - 1e-9, x.ruleKey()); // keeps 15% at its minimum
                assertTrue(off + 30 <= v * 0.40 + 1e-9, x.ruleKey());         // within 40% of the price
            }
            assertTrue(l.stream().allMatch(x -> x.percent() >= 100), "flat steps only");
        }
        assertEquals("YUM39OFF199", OfferLadder.codeName("yum-veg", r.get(0)));
    }

    @Test
    void noLadderWhenSellingBelowCost() {
        assertTrue(OfferLadder.rungs("x", -0.18, 30, 15, 40).isEmpty());
    }

    @org.junit.jupiter.api.Test
    void ruleKeysFitTheColumn_forEveryOutletAndSet() {
        for (String outlet : java.util.List.of("swadmahal", "yum-veg", "oye-tandoors", "combo-house", "a-very-long-outlet-name-indeed"))
            for (OfferLadder.Variant v : OfferLadder.VARIANTS)
                for (OfferLadder.Rung r : OfferLadder.rungs(outlet, 0.6, 20, 15, 40, v))
                    org.junit.jupiter.api.Assertions.assertTrue(r.ruleKey().length() <= 64, r.ruleKey());
    }

    @org.junit.jupiter.api.Test
    void newOutletWithMarginGetsOffers() {
        org.junit.jupiter.api.Assertions.assertFalse(OfferLadder.rungs("combo-house", 0.6, 20, 15, 40).isEmpty());
    }
}
