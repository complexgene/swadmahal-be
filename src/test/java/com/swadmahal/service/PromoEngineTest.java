package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PromoEngineTest {

    @Test
    void codeNamesSayOutletAndDeal() {
        assertTrue(PromoEngineService.codeName("oye-tandoors", false, 20, 60, new Random(1)).matches("OYE20UPTO60-[A-Z2-9]{3}"));
        assertTrue(PromoEngineService.codeName("swadmahal", true, 0, 0, new Random(1)).startsWith("SWDFREEDEL-"));
        assertTrue(PromoEngineService.codeName("yum-veg", false, 15, 50, new Random(1)).startsWith("YUM15UPTO50-"));
        assertTrue(PromoEngineService.codeName("yum-veg", false, 100, 50, new Random(1)).startsWith("YUM50OFF-"));
    }

    @Test
    void flatOfferIsAFixedAmountAboveTheMinimum() {
        PromoCode p = new PromoCode();
        p.setDiscountPercent(100);
        p.setCapRupees(50);
        p.setMinOrderValue(179);
        p.setOutletId("yum-veg");
        assertEquals("₹50 OFF", PromoEligibility.headline(p));
        assertEquals(50.0, PromoEligibility.savings(p, 400, 20, Map.of("yum-veg", 250.0)));
    }

    @Test
    void outletCodeCountsOnlyThatOutlet() {
        PromoCode p = new PromoCode();
        p.setDiscountPercent(20);
        p.setCapRupees(60);
        p.setOutletId("oye-tandoors");
        Map<String, Double> cart = Map.of("oye-tandoors", 150.0, "swadmahal", 400.0);
        assertEquals(150.0, PromoEligibility.scoped(p, 550, cart));
        assertEquals(30.0, PromoEligibility.savings(p, 550, 20, cart));
        assertEquals(0.0, PromoEligibility.scoped(p, 550, null)); // old app: can't use outlet codes
        p.setOutletId(null);
        assertEquals(550.0, PromoEligibility.scoped(p, 550, cart));
    }
}
