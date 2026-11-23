package com.swadmahal.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeliveryChargeServiceTest {

    private DeliveryChargeService service() {
        DeliveryChargeService s = new DeliveryChargeService();
        ReflectionTestUtils.setField(s, "outletLatitude", 22.89);
        ReflectionTestUtils.setField(s, "outletLongitude", 88.02);
        ReflectionTestUtils.setField(s, "freeKm", 3.0);
        ReflectionTestUtils.setField(s, "perKmRate", 8.0);
        ReflectionTestUtils.setField(s, "maxKm", 15.0);
        ReflectionTestUtils.setField(s, "riderBaseFee", 30.0);
        ReflectionTestUtils.setField(s, "riderBaseKm", 3.0);
        ReflectionTestUtils.setField(s, "riderPerKmRate", 8.0);
        return s;
    }

    @Test
    void freeUpToThreeKm() {
        assertEquals(0.0, service().chargeFor(0.0));
        assertEquals(0.0, service().chargeFor(3.0));
    }

    @Test
    void eightRupeesPerStartedKmBeyondThree() {
        assertEquals(8.0, service().chargeFor(3.1));
        assertEquals(8.0, service().chargeFor(4.0));
        assertEquals(16.0, service().chargeFor(4.1));
        assertEquals(56.0, service().chargeFor(10.0));
    }

    @Test
    void quoteMeasuresStraightLineDistance() {
        // 0.045° of latitude ≈ 5.0 km due north → 2 chargeable km
        DeliveryChargeService.Quote q = service().quote(22.935, 88.02);
        assertEquals(5.0, q.distanceKm());
        assertEquals(16.0, q.deliveryCharge());
    }

    @Test
    void beyondMaxRadiusIsNotServiceable() {
        // ~20 km north of the outlet
        DeliveryChargeService.Quote q = service().quote(23.07, 88.02);
        assertEquals(false, q.serviceable());
        assertEquals(0.0, q.deliveryCharge());
    }

    @Test
    void reviewerIsAlwaysServiceableAndFree() {
        // New York
        DeliveryChargeService.Quote q = service().quote(40.71, -74.0, true);
        assertEquals(true, q.serviceable());
        assertEquals(0.0, q.deliveryCharge());
    }

    @Test
    void riderGetsBaseFeeUpToThreeKmThenEightPerStartedKm() {
        assertEquals(30.0, service().riderFeeFor(0.0));
        assertEquals(30.0, service().riderFeeFor(3.0));
        assertEquals(38.0, service().riderFeeFor(3.1));
        assertEquals(62.0, service().riderFeeFor(6.6));
        assertEquals(78.0, service().riderFeeFor(8.8));
    }
}
