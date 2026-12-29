package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PromoEngineTest {

    @Test
    void codeNamesSayTheDeal() {
        assertTrue(PromoEngineService.codeName("oye-tandoors", false, 20, 60, 199, new Random(1)).matches("GET20UPTO60-[A-Z2-9]{3}"));
        assertTrue(PromoEngineService.codeName("swadmahal", true, 0, 0, 149, new Random(1)).startsWith("GETFREEDEL-"));
        assertTrue(PromoEngineService.codeName("yum-veg", false, 100, 89, 149, new Random(1)).startsWith("GET89OFF149-"));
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

    @Test
    void iosVersionCompare() {
        org.junit.jupiter.api.Assertions.assertTrue(com.swadmahal.controller.MenuController.isOlder("1.0.44", "1.0.46"));
        org.junit.jupiter.api.Assertions.assertFalse(com.swadmahal.controller.MenuController.isOlder("1.0.46", "1.0.46"));
        org.junit.jupiter.api.Assertions.assertFalse(com.swadmahal.controller.MenuController.isOlder("1.1.0", "1.0.46"));
    }

    @Test
    void offerBudgetIsAShareOfGrossSalesWithAMinimum() {
        assertEquals(1500, OfferBudget.budget(10, 1500, 4000));   // slow week: the minimum
        assertEquals(2500, OfferBudget.budget(10, 1500, 25000));  // 10% of ₹25,000
        assertEquals(0, OfferBudget.budget(0, 0, 25000));          // 0% and no minimum: no limit
    }

    @Test
    void itemCostIsCostPriceElseFortyPercentOfDineIn() {
        // Cost price set: that's the cost.
        assertEquals(60.0, ProfitFloor.unitCost(new ProfitFloor.Item("x", "swadmahal", 150, 120, 60, true), 150, 40));
        // No cost price: 40% of dine-in ₹120.
        assertEquals(48.0, ProfitFloor.unitCost(new ProfitFloor.Item("x", "swadmahal", 150, 120, 0, true), 150, 40));
        // Unknown item: assume no margin at all.
        assertEquals(150.0, ProfitFloor.unitCost(null, 150, 40));
        // Same rounding as the menu: ₹199 with 20% off online = ₹159.
        assertEquals(159.0, ProfitFloor.price(199, 0, 20, 0));
    }
}
