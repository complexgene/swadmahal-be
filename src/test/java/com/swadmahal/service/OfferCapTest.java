package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** An outlet never shows more than 5 offers, and only one welcome offer. */
class OfferCapTest {

    static Map<String, Object> offer(String code, String outlet, int min, boolean first, boolean freeDel, boolean personal) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("outletId", outlet);
        m.put("minOrderValue", min);
        m.put("firstOrderOnly", first);
        m.put("freeDelivery", freeDel);
        m.put("personal", personal);
        return m;
    }

    static long shownAt(List<Map<String, Object>> l, String outlet) {
        return l.stream().filter(m -> m.get("outletId") == null || outlet.equals(m.get("outletId"))).count();
    }

    @Test
    void capsEachOutletAtFive() {
        List<Map<String, Object>> all = new ArrayList<>();
        all.add(offer("WELCOME50", null, 159, true, false, false));
        all.add(offer("FREEDEL", null, 0, false, true, false));
        all.add(offer("SWDWELCOME30P", "swadmahal", 299, true, false, false));
        for (int min : new int[]{149, 199, 249, 299, 349, 499, 699}) all.add(offer("SWD" + min, "swadmahal", min, false, false, false));
        all.add(offer("ME20", "yum-veg", 199, false, false, true));
        for (int min : new int[]{199, 299, 499, 699}) all.add(offer("YUM" + min, "yum-veg", min, false, false, false));

        List<Map<String, Object>> capped = PromoEligibility.capPerOutlet(all, 5);
        assertEquals(5, shownAt(capped, "swadmahal"));
        assertEquals(5, shownAt(capped, "yum-veg"));
        // One welcome offer only (the global one), free delivery kept.
        assertEquals(1, capped.stream().filter(m -> Boolean.TRUE.equals(m.get("firstOrderOnly"))).count());
        assertTrue(capped.stream().anyMatch(m -> "FREEDEL".equals(m.get("code"))));
        // Swadmahal steps: easiest and biggest both kept.
        assertTrue(capped.stream().anyMatch(m -> "SWD149".equals(m.get("code"))));
        assertTrue(capped.stream().anyMatch(m -> "SWD699".equals(m.get("code"))));
        // A personal offer always survives.
        assertTrue(capped.stream().anyMatch(m -> "ME20".equals(m.get("code"))));
    }

    @Test
    void shortListsAreUntouched() {
        List<Map<String, Object>> few = List.of(offer("A", "swadmahal", 199, false, false, false),
                offer("B", "swadmahal", 299, false, false, false));
        assertEquals(2, PromoEligibility.capPerOutlet(few, 5).size());
    }
}
