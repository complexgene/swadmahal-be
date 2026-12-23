package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OutletBrandServiceTest {
    @Test
    void slugs() {
        assertEquals("yum-veg-restaurant", OutletBrandService.slug("Yum Veg Restaurant"));
        assertEquals("oye-tandoors", OutletBrandService.slug("  Oye Tandoors! "));
        assertEquals("outlet", OutletBrandService.slug("স্বাদমহল"));
    }

    private static OutletBrandService.Outlet outlet(String mode, Double value) {
        return new OutletBrandService.Outlet("x", "X", null, null, false, true, 1, mode, value, null, null, null);
    }

    @Test
    void shownRating() {
        assertEquals(4.7, OutletBrandService.shownRating(outlet("AUTO", null), 4.7));
        assertEquals(null, OutletBrandService.shownRating(outlet("AUTO", null), 4.4));
        assertEquals(null, OutletBrandService.shownRating(outlet("AUTO", null), null));
        assertEquals(4.8, OutletBrandService.shownRating(outlet("CUSTOM", 4.8), 4.2));
        assertEquals(null, OutletBrandService.shownRating(outlet("HIDDEN", null), 4.9));
    }
}
