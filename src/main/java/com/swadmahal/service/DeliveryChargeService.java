package com.swadmahal.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Customer-facing delivery charge, by straight-line distance from the outlet:
 * the first {@code delivery.free-km} km are free, then
 * {@code delivery.per-km-rate} rupees for each started km beyond that
 * (e.g. 3.2 km → 1 chargeable km → ₹8; 5.0 km → 2 → ₹16).
 *
 * The rider's payout (Order.deliveryFee) is separate and never reduced by
 * customer promos: {@code rider.base-fee} covers the first
 * {@code rider.base-km} km, then {@code rider.per-km-rate} rupees for each
 * started km beyond (e.g. 6.6 km → ₹30 + 4 × ₹8 = ₹62).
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

    @Value("${delivery.max-km:15}")
    private double maxKm;

    @Value("${rider.base-fee:30}")
    private double riderBaseFee;

    @Value("${rider.base-km:3}")
    private double riderBaseKm;

    @Value("${rider.per-km-rate:8}")
    private double riderPerKmRate;

    public record Quote(double distanceKm, double deliveryCharge, double freeKm, double perKmRate,
                        double maxKm, boolean serviceable) {}

    public Quote quote(double customerLatitude, double customerLongitude) {
        return quote(customerLatitude, customerLongitude, false);
    }

    /**
     * @param reviewer the App Store reviewer (often in the US) gets a free,
     *                 serviceable quote so they can complete the order flow.
     */
    public Quote quote(double customerLatitude, double customerLongitude, boolean reviewer) {
        double km = distanceKm(outletLatitude, outletLongitude, customerLatitude, customerLongitude);
        double roundedKm = Math.round(km * 10) / 10.0;
        if (reviewer) {
            return new Quote(roundedKm, 0.0, freeKm, perKmRate, maxKm, true);
        }
        boolean serviceable = roundedKm <= maxKm;
        return new Quote(roundedKm, serviceable ? chargeFor(roundedKm) : 0.0, freeKm, perKmRate, maxKm, serviceable);
    }

    public String notServiceableMessage() {
        return "Sorry, we only deliver within " + (int) maxKm + " km of our outlet in Tarakeswar.";
    }

    double chargeFor(double km) {
        if (km <= freeKm) return 0.0;
        return Math.ceil(km - freeKm) * perKmRate;
    }

    /** Rider payout for an order without a pinned location (distance unknown). */
    public double riderBaseFee() {
        return riderBaseFee;
    }

    public double riderFeeFor(double km) {
        if (km <= riderBaseKm) return riderBaseFee;
        return riderBaseFee + Math.ceil(km - riderBaseKm) * riderPerKmRate;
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
