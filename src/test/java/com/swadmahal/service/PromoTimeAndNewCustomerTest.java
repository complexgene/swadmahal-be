package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PromoTimeAndNewCustomerTest {

    static final String MEALS = "12:00-15:00,19:30-22:30";

    @Test
    void inHours() {
        assertTrue(PromoEligibility.inHours(MEALS, LocalTime.of(12, 0)));
        assertTrue(PromoEligibility.inHours(MEALS, LocalTime.of(14, 59)));
        assertFalse(PromoEligibility.inHours(MEALS, LocalTime.of(15, 0)));
        assertFalse(PromoEligibility.inHours(MEALS, LocalTime.of(17, 0)));
        assertTrue(PromoEligibility.inHours(MEALS, LocalTime.of(21, 0)));
        assertTrue(PromoEligibility.inHours("22:00-02:00", LocalTime.of(1, 0)));   // past midnight
        assertFalse(PromoEligibility.inHours("garbage", LocalTime.of(13, 0)));
    }

    @Test
    void labels() {
        assertEquals("lunch & dinner", PromoEligibility.mealLabel(MEALS));
        assertEquals("from 12 PM–3 PM and 7:30 PM–10:30 PM", PromoEligibility.hoursLabel(MEALS));
    }

    @Test
    void headlineSaysWhoAndWhen() {
        PromoCode deal = flat("DEAL60ON129", 60, 129);
        deal.setMaxPriorOrders(4);
        assertEquals("₹60 OFF · first 5 orders", PromoEligibility.headline(deal));
        PromoCode meal = flat("MEALTIME", 75, 249);
        meal.setActiveHours(MEALS);
        assertEquals("₹75 OFF · lunch & dinner", PromoEligibility.headline(meal));
    }

    @Test
    void capKeepsWelcomeNewCustomerAndMealOffersPlusSteps() {
        List<Map<String, Object>> offers = new ArrayList<>(List.of(
                m("WELCOME50", null, 159, "firstOrderOnly"),
                m("DEAL60ON129", null, 129, "newCustomer"),
                m("MEALTIME", null, 249, "timed"),
                m("FREEDEL", null, 0, "freeDelivery"),
                m("SWD49OFF159", "swadmahal", 159, null),
                m("SWD99OFF249", "swadmahal", 249, null),
                m("SWD149OFF399", "swadmahal", 399, null)));
        List<String> kept = PromoEligibility.capPerOutlet(offers, 5).stream().map(x -> (String) x.get("code")).toList();
        assertTrue(kept.containsAll(List.of("WELCOME50", "DEAL60ON129", "MEALTIME")), kept.toString());
        assertEquals(5, kept.size(), kept.toString());
        assertFalse(kept.contains("FREEDEL"), "free delivery gives way to the bigger launch offers");
    }

    private static PromoCode flat(String code, int off, int min) {
        PromoCode p = new PromoCode();
        p.setCode(code);
        p.setDiscountPercent(100);
        p.setCapRupees(off);
        p.setMinOrderValue(min);
        return p;
    }

    private static Map<String, Object> m(String code, String outlet, int min, String flag) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("code", code);
        x.put("outletId", outlet);
        x.put("minOrderValue", min);
        x.put("personal", false);
        x.put("firstOrderOnly", "firstOrderOnly".equals(flag));
        x.put("newCustomer", "newCustomer".equals(flag));
        x.put("timed", "timed".equals(flag));
        x.put("freeDelivery", "freeDelivery".equals(flag));
        return x;
    }
}
