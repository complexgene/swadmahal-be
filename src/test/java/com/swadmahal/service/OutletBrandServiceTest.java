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
}
