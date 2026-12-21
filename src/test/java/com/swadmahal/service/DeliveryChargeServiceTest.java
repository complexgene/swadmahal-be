package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeliveryChargeServiceTest {

    private static final DeliveryChargeService.Settings DEFAULT = new DeliveryChargeService.Settings(true, 3.0, 8);

    private final MenuConfig cfg = new MenuConfig();

    private DeliveryChargeService service() {
        MenuConfigRepository repo = mock(MenuConfigRepository.class);
        when(repo.findById(1)).thenReturn(Optional.of(cfg));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        RoadDistanceService road = mock(RoadDistanceService.class);
        // Router "down" → straight-line distance, which these tests assume.
        when(road.shortestKm(anyDouble(), anyDouble(), anyDouble(), anyDouble())).thenReturn(java.util.OptionalDouble.empty());
        DeliveryChargeService s = new DeliveryChargeService(repo, road);
        ReflectionTestUtils.setField(s, "outletLatitude", 22.89);
        ReflectionTestUtils.setField(s, "outletLongitude", 88.02);
        ReflectionTestUtils.setField(s, "maxKm", 15.0);
        return s;
    }

    @Test
    void freeUpToThreeKm() {
        assertEquals(0.0, DeliveryChargeService.chargeFor(0.0, DEFAULT));
        assertEquals(0.0, DeliveryChargeService.chargeFor(3.0, DEFAULT));
    }

    @Test
    void eightRupeesPerStartedKmBeyondThree() {
        assertEquals(8.0, DeliveryChargeService.chargeFor(3.1, DEFAULT));
        assertEquals(8.0, DeliveryChargeService.chargeFor(4.0, DEFAULT));
        assertEquals(16.0, DeliveryChargeService.chargeFor(4.1, DEFAULT));
        assertEquals(56.0, DeliveryChargeService.chargeFor(10.0, DEFAULT));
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
    void nearestPicksTheInRangePlaceClosestToTheCustomer() {
        // Customer ~20 km due north; range 15 km → edge ~14.7 km north.
        List<PlaceNameService.Place> places = List.of(
                new PlaceNameService.Place("Inside", 23.01, 88.02),    // ~13.3 km from outlet, ~6.7 km from customer
                new PlaceNameService.Place("Farther", 22.99, 88.03),   // inside, but farther from the customer
                new PlaceNameService.Place("Outside", 23.04, 88.02));  // ~16.7 km from outlet, out of range
        DeliveryChargeService.Nearest n = service().nearestServiceable(23.07, 88.02, (lat, lng, r) -> places);
        assertEquals("Inside", n.place());
        assertEquals(6.7, n.kmFromYou());
        assertEquals("south", n.direction());
        assertEquals("The closest we deliver to you is around Inside, about 6.7 km to your south.", n.message());
    }

    @Test
    void nearestFallsBackToTheEdgeOfTheRange() {
        DeliveryChargeService.Nearest n = service().nearestServiceable(23.07, 88.02, (lat, lng, r) -> List.of());
        assertEquals("Tarakeswar", n.place());
        // 20.0 km away, edge at 14.7 km → 5.3 km south of the customer
        assertEquals(5.3, n.kmFromYou());
        assertEquals("The closest we deliver to you is about 5.3 km to your south, towards Tarakeswar.", n.message());
    }

    @Test
    void landmarkOffToTheSideIsNotUsed() {
        // In range but well west of the line from the customer to the outlet.
        DeliveryChargeService.Nearest n = service().nearestServiceable(23.07, 88.02,
                (lat, lng, r) -> List.of(new PlaceNameService.Place("Sideways", 22.97, 87.93)));
        assertEquals("The closest we deliver to you is about 5.3 km to your south, towards Tarakeswar.", n.message());
    }

    @Test
    void placeDeepInsideTheRangeIsOnlyALandmark() {
        // Only named place is ~6.7 km north of the outlet, ~8 km short of the edge.
        DeliveryChargeService.Nearest n = service().nearestServiceable(23.07, 88.02,
                (lat, lng, r) -> List.of(new PlaceNameService.Place("Town", 22.95, 88.02)));
        assertEquals(5.3, n.kmFromYou());
        assertEquals("The closest we deliver to you is about 5.3 km to your south, towards Town.", n.message());
    }

    @Test
    void compassPoints() {
        assertEquals("north", DeliveryChargeService.compass(0));
        assertEquals("north", DeliveryChargeService.compass(350));
        assertEquals("south-west", DeliveryChargeService.compass(225));
    }

    @Test
    void reviewerIsAlwaysServiceableAndFree() {
        // New York
        DeliveryChargeService.Quote q = service().quote(40.71, -74.0, true);
        assertEquals(true, q.serviceable());
        assertEquals(0.0, q.deliveryCharge());
    }

    @Test
    void partnerTunedRateAndFreeKmApply() {
        DeliveryChargeService s = service();
        s.updateSettings(null, 2.0, 6);
        // 5.0 km, 2 free → 3 chargeable km × ₹6
        assertEquals(18.0, s.quote(22.935, 88.02).deliveryCharge());
    }

    @Test
    void switchedOffMakesEveryDeliveryFree() {
        DeliveryChargeService s = service();
        s.updateSettings(false, null, null);
        DeliveryChargeService.Quote q = s.quote(22.935, 88.02);
        assertEquals(0.0, q.deliveryCharge());
        assertEquals(false, q.chargeEnabled());
        assertEquals(true, q.serviceable());
    }

    @Test
    void rejectsOutOfRangeSettings() {
        assertThrows(IllegalArgumentException.class, () -> service().updateSettings(null, null, -1));
        assertThrows(IllegalArgumentException.class, () -> service().updateSettings(null, 20.0, null));
    }

    @Test
    void riderGetsBaseFeeUpToThreeKmThenEightPerStartedKm() {
        assertEquals(30.0, service().riderFeeFor(0.0));
        assertEquals(30.0, service().riderFeeFor(3.0));
        assertEquals(38.0, service().riderFeeFor(3.1));
        assertEquals(62.0, service().riderFeeFor(6.6));
        assertEquals(78.0, service().riderFeeFor(8.8));
    }

    @Test
    void partnerTunedRiderPayApplies() {
        DeliveryChargeService s = service();
        s.updateRiderSettings(25, 2.0, 10);
        // 6.6 km, 2 base → 5 started km × ₹10 on top of ₹25
        assertEquals(75.0, s.riderFeeFor(6.6));
        assertEquals(25.0, s.riderBaseFee());
        assertThrows(IllegalArgumentException.class, () -> s.updateRiderSettings(null, null, 101));
    }
}
