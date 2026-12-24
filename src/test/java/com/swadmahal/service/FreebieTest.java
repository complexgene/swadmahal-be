package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FreebieTest {

    static Map<String, Object> f(long id, String outlet, int min, boolean firstOnly) {
        return Map.of("id", id, "outletId", outlet, "menuItemId", "item" + id, "minOrder", min,
                "firstOrderOnly", firstOnly, "value", 60);
    }

    static final List<Map<String, Object>> LIVE = List.of(
            f(1, "swadmahal", 199, false),  // Masala Coke
            f(2, "swadmahal", 199, false),  // Lassi — a choice at the same amount
            f(3, "swadmahal", 399, false),  // Gulab Jamun
            f(4, "yum-veg", 199, true));

    @Test
    void customersPickIsGivenWhenTheOutletTotalReachesIt() {
        assertEquals(2L, FreebieService.pick(LIVE, List.of(2L), "swadmahal", 250, false).get("id"));
        assertNull(FreebieService.pick(LIVE, List.of(3L), "swadmahal", 250, false)); // ₹399 not reached
        assertEquals(3L, FreebieService.pick(LIVE, List.of(3L), "swadmahal", 450, false).get("id"));
    }

    @Test
    void nothingWithoutAPickOrAtAnotherOutlet() {
        assertNull(FreebieService.pick(LIVE, List.of(), "swadmahal", 999, false));
        assertNull(FreebieService.pick(LIVE, List.of(1L), "yum-veg", 999, true)); // pick is for Swadmahal
    }

    @Test
    void firstOrderOnlyFreebie() {
        assertNull(FreebieService.pick(LIVE, List.of(4L), "yum-veg", 300, false));
        assertNotNull(FreebieService.pick(LIVE, List.of(4L), "yum-veg", 300, true));
    }
}
