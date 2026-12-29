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
    void ladderKeepsThirtyRupeesAtSwadmahalMargins() {
        // 33.8% margin after cost, ₹30 worst-case delivery cost, ₹30 minimum profit.
        List<OfferLadder.Rung> r = OfferLadder.rungs("yum-veg", 0.338, 30, 30);
        assertEquals("L:yum-veg:F299", r.get(0).ruleKey());
        assertEquals(39, r.get(0).cap());   // 299 × 33.8% = 101 − 60 = 41 → ₹39
        assertEquals(69, r.get(1).cap());   // 399 → 74.9 → ₹69
        assertEquals(99, r.get(2).cap());   // 499 → 108.7 → ₹99
        for (OfferLadder.Rung x : r) {
            double off = x.percent() >= 100 ? x.cap() : x.minOrder() * x.percent() / 100.0;
            assertTrue(x.minOrder() * 0.338 - 30 - off >= 30, x.ruleKey()); // profit at its minimum ≥ ₹30
        }
        assertTrue(r.stream().anyMatch(x -> x.percent() < 100)); // and a % offer
        assertEquals("YUM39OFF299", OfferLadder.codeName("yum-veg", r.get(0)));
    }

    @Test
    void noLadderWhenSellingBelowCost() {
        assertTrue(OfferLadder.rungs("x", -0.18, 30, 30).isEmpty());
    }
}
