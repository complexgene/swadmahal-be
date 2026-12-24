package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FreebieTest {

    static Map<String, Object> f(String outlet, String item, int min, boolean firstOnly) {
        return Map.of("outletId", outlet, "menuItemId", item, "minOrder", min, "firstOrderOnly", firstOnly, "value", 60);
    }

    @Test
    void biggestFreebieTheOutletTotalQualifiesFor() {
        var live = List.of(f("swadmahal", "coke", 199, false), f("swadmahal", "jamun", 399, false), f("yum-veg", "lassi", 199, false));
        assertNull(FreebieService.pick(live, "swadmahal", 150, false));
        assertEquals("coke", FreebieService.pick(live, "swadmahal", 250, false).get("menuItemId"));
        assertEquals("jamun", FreebieService.pick(live, "swadmahal", 450, false).get("menuItemId"));
        assertNull(FreebieService.pick(live, "oye-tandoors", 999, false)); // nothing set up there
    }

    @Test
    void firstOrderOnlyFreebie() {
        var live = List.of(f("swadmahal", "coke", 199, true));
        assertNull(FreebieService.pick(live, "swadmahal", 300, false));
        assertNotNull(FreebieService.pick(live, "swadmahal", 300, true));
    }
}
