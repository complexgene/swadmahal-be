package com.swadmahal.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Customer-facing delivery charge, by straight-line distance from the outlet:
 * the first {@code delivery.free-km} km are free, then
 * {@code delivery.per-km-rate} rupees for each started km beyond that
 * (e.g. 3.2 km → 1 chargeable km → ₹8; 5.0 km → 2 → ₹16).
 *
 * Separate from Order.deliveryFee, which is the rider's payout and is
 * deliberately left as-is.
 */
@Service
public class DeliveryChargeService {

    private static final double EARTH_RADIUS_KM = 6371.0;

    @Value("${restaurant.pickup.latitude:22.8875596}")
    private double outletLatitude;

    @Value("${restaurant.pickup.longitude:88.0001278}")
    private double outletLongitude;

    @Value("${delivery.free-km:3}")
    private double freeKm;

    @Value("${delivery.per-km-rate:8}")
    private double perKmRate;

    public record Quote(double distanceKm, double deliveryCharge, double freeKm, double perKmRate) {}

    public Quote quote(double customerLatitude, double customerLongitude) {
        double km = distanceKm(outletLatitude, outletLongitude, customerLatitude, customerLongitude);
        double roundedKm = Math.round(km * 10) / 10.0;
        return new Quote(roundedKm, chargeFor(roundedKm), freeKm, perKmRate);
    }

    double chargeFor(double km) {
        if (km <= freeKm) return 0.0;
        return Math.ceil(km - freeKm) * perKmRate;
    }

    /** Haversine great-circle distance. */
    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return EARTH_RADIUS_KM * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
