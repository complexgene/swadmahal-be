package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Customer-facing delivery charge, by straight-line distance from the outlet:
 * the first {@code deliveryFreeKm} km are free, then {@code deliveryPerKmRate}
 * rupees for each started km beyond that (e.g. at 3 km / ₹8: 3.2 km → ₹8;
 * 5.0 km → ₹16). Both, and an on/off switch, live in MenuConfig and are set
 * from the partner app.
 *
 * The rider's payout (Order.deliveryFee) is separate and never reduced by
 * customer promos: {@code riderBaseFee} covers the first {@code riderBaseKm}
 * km, then {@code riderPerKmRate} rupees for each started km beyond (e.g. at
 * ₹30 / 3 km / ₹8: 6.6 km → ₹30 + 4 × ₹8 = ₹62). Also set from the partner app.
 */
@Service
@RequiredArgsConstructor
public class DeliveryChargeService {

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final String OUTLET_TOWN = "Tarakeswar";

    @Value("${restaurant.pickup.latitude:22.8875596}")
    private double outletLatitude;

    @Value("${restaurant.pickup.longitude:88.0001278}")
    private double outletLongitude;

    private final MenuConfigRepository menuConfigRepo;
    private final RoadDistanceService roadDistance;

    @Value("${delivery.max-km:12}")
    private double maxKm;


    /** {@code nearest} is only filled in for an out-of-range address on the cart's quote. */
    public record Quote(double distanceKm, double deliveryCharge, double freeKm, double perKmRate,
                        double maxKm, boolean serviceable, boolean chargeEnabled, Nearest nearest) {
        public Quote withNearest(Nearest n) {
            return new Quote(distanceKm, deliveryCharge, freeKm, perKmRate, maxKm, serviceable, chargeEnabled, n);
        }
    }

    /**
     * The closest we deliver to an out-of-range customer: a named place inside
     * the range if one is known ({@code place} null otherwise), how far it is
     * from them, and which way ("south-west").
     */
    public record Nearest(String place, double latitude, double longitude, double kmFromYou,
                          String direction, String message) {}

    /** Named places near a point, e.g. {@link PlaceNameService#placesNear}. */
    @FunctionalInterface
    public interface PlaceLookup {
        List<PlaceNameService.Place> placesNear(double lat, double lng, double radiusKm);
    }

    public record Settings(boolean enabled, double freeKm, int perKmRate) {}

    public record RiderSettings(int baseFee, double baseKm, int perKmRate) {}

    public Quote quote(double customerLatitude, double customerLongitude) {
        return quote(customerLatitude, customerLongitude, false);
    }

    /**
     * @param reviewer the App Store reviewer (often in the US) gets a free,
     *                 serviceable quote so they can complete the order flow.
     */
    public Quote quote(double customerLatitude, double customerLongitude, boolean reviewer) {
        // Shortest road route (what a rider actually travels), like the
        // distance a maps app shows; straight line only if routing is down.
        double straight = distanceKm(outletLatitude, outletLongitude, customerLatitude, customerLongitude);
        double km = reviewer || straight > maxKm * 3
                ? straight // far away (e.g. reviewer abroad): don't ask the router
                : roadDistance.shortestKm(outletLatitude, outletLongitude, customerLatitude, customerLongitude)
                        .orElse(straight);
        double roundedKm = Math.round(km * 10) / 10.0;
        Settings s = settings();
        if (reviewer) {
            return new Quote(roundedKm, 0.0, s.freeKm(), s.perKmRate(), maxKm, true, s.enabled(), null);
        }
        boolean serviceable = roundedKm <= maxKm;
        return new Quote(roundedKm, serviceable ? chargeFor(roundedKm, s) : 0.0,
                s.freeKm(), s.perKmRate(), maxKm, serviceable, s.enabled(), null);
    }

    /**
     * For an address outside the range: the edge of the range in the
     * customer's direction, and the named place inside the range that is
     * closest to them (looked up around that edge point). A place close to
     * the edge is given as the spot itself ("around Dashghara"); one deeper
     * inside only as a landmark for the direction ("towards Champadanga"),
     * since village entries are sparse in OpenStreetMap here. {@code place}
     * is that spot or landmark.
     */
    public Nearest nearestServiceable(double customerLatitude, double customerLongitude, PlaceLookup lookup) {
        // Just inside the edge, so the point itself still rounds as serviceable.
        double edgeKm = Math.max(0, maxKm - 0.3);
        double bearing = bearingDeg(outletLatitude, outletLongitude, customerLatitude, customerLongitude);
        double[] edge = destination(outletLatitude, outletLongitude, bearing, edgeKm);

        PlaceNameService.Place best = null;
        double bestKm = Double.MAX_VALUE;
        for (PlaceNameService.Place p : lookup.placesNear(edge[0], edge[1], 10)) {
            if (distanceKm(outletLatitude, outletLongitude, p.latitude(), p.longitude()) > edgeKm) continue;
            double km = distanceKm(customerLatitude, customerLongitude, p.latitude(), p.longitude());
            if (km < bestKm) {
                best = p;
                bestKm = km;
            }
        }

        boolean atPlace = best != null && distanceKm(edge[0], edge[1], best.latitude(), best.longitude()) <= 2.0;
        double lat = atPlace ? best.latitude() : edge[0];
        double lng = atPlace ? best.longitude() : edge[1];
        double km = Math.round(distanceKm(customerLatitude, customerLongitude, lat, lng) * 10) / 10.0;
        double towardsEdge = bearingDeg(customerLatitude, customerLongitude, lat, lng);
        String direction = compass(towardsEdge);
        if (atPlace) {
            return new Nearest(best.name(), lat, lng, km, direction, String.format(
                    "The closest we deliver to you is around %s, about %.1f km to your %s.", best.name(), km, direction));
        }
        // The edge is on the straight line to the outlet, so the outlet's town is
        // always the right way; a nearer place is used only if it's that way too.
        String landmark = best != null && angleBetween(towardsEdge,
                bearingDeg(customerLatitude, customerLongitude, best.latitude(), best.longitude())) <= 30
                ? best.name() : OUTLET_TOWN;
        return new Nearest(landmark, lat, lng, km, direction, String.format(
                "The closest we deliver to you is about %.1f km to your %s, towards %s.", km, direction, landmark));
    }

    public Settings settings() {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
        return new Settings(!Boolean.FALSE.equals(cfg.getDeliveryChargeEnabled()),
                cfg.getDeliveryFreeKm() != null ? cfg.getDeliveryFreeKm() : 3.0,
                cfg.getDeliveryPerKmRate() != null ? cfg.getDeliveryPerKmRate() : 8);
    }

    public Settings updateSettings(Boolean enabled, Double freeKm, Integer perKmRate) {
        if (freeKm != null && (freeKm < 0 || freeKm > maxKm)) {
            throw new IllegalArgumentException("Free distance must be between 0 and " + (int) maxKm + " km");
        }
        if (perKmRate != null && (perKmRate < 0 || perKmRate > 100)) {
            throw new IllegalArgumentException("Rate per km must be between ₹0 and ₹100");
        }
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> menuConfigRepo.save(new MenuConfig()));
        if (enabled != null) cfg.setDeliveryChargeEnabled(enabled);
        if (freeKm != null) cfg.setDeliveryFreeKm(Math.round(freeKm * 10) / 10.0);
        if (perKmRate != null) cfg.setDeliveryPerKmRate(perKmRate);
        menuConfigRepo.save(cfg);
        return settings();
    }

    public String notServiceableMessage() {
        return "Sorry, we only deliver within " + (int) maxKm + " km of our outlet in " + OUTLET_TOWN + ".";
    }

    static double chargeFor(double km, Settings s) {
        if (!s.enabled() || km <= s.freeKm()) return 0.0;
        return Math.ceil(km - s.freeKm()) * s.perKmRate();
    }

    public RiderSettings riderSettings() {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
        return new RiderSettings(cfg.getRiderBaseFee() != null ? cfg.getRiderBaseFee() : 30,
                cfg.getRiderBaseKm() != null ? cfg.getRiderBaseKm() : 3.0,
                cfg.getRiderPerKmRate() != null ? cfg.getRiderPerKmRate() : 8);
    }

    public RiderSettings updateRiderSettings(Integer baseFee, Double baseKm, Integer perKmRate) {
        if (baseFee != null && (baseFee < 0 || baseFee > 500)) {
            throw new IllegalArgumentException("Base pay must be between ₹0 and ₹500");
        }
        if (baseKm != null && (baseKm < 0 || baseKm > maxKm)) {
            throw new IllegalArgumentException("Base distance must be between 0 and " + (int) maxKm + " km");
        }
        if (perKmRate != null && (perKmRate < 0 || perKmRate > 100)) {
            throw new IllegalArgumentException("Rate per km must be between ₹0 and ₹100");
        }
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> menuConfigRepo.save(new MenuConfig()));
        if (baseFee != null) cfg.setRiderBaseFee(baseFee);
        if (baseKm != null) cfg.setRiderBaseKm(Math.round(baseKm * 10) / 10.0);
        if (perKmRate != null) cfg.setRiderPerKmRate(perKmRate);
        menuConfigRepo.save(cfg);
        return riderSettings();
    }

    /** Rider payout for an order without a pinned location (distance unknown). */
    public double riderBaseFee() {
        return riderSettings().baseFee();
    }

    public double riderFeeFor(double km) {
        return riderFeeFor(km, riderSettings());
    }

    static double riderFeeFor(double km, RiderSettings r) {
        if (km <= r.baseKm()) return r.baseFee();
        return r.baseFee() + Math.ceil(km - r.baseKm()) * r.perKmRate();
    }

    /** Initial great-circle bearing from point 1 to point 2, 0–360° clockwise from north. */
    static double bearingDeg(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLon);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** The point {@code km} away from (lat, lon) along {@code bearing}; returns {lat, lon}. */
    static double[] destination(double lat, double lon, double bearing, double km) {
        double d = km / EARTH_RADIUS_KM;
        double b = Math.toRadians(bearing);
        double phi1 = Math.toRadians(lat);
        double lambda1 = Math.toRadians(lon);
        double phi2 = Math.asin(Math.sin(phi1) * Math.cos(d) + Math.cos(phi1) * Math.sin(d) * Math.cos(b));
        double lambda2 = lambda1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(phi1),
                Math.cos(d) - Math.sin(phi1) * Math.sin(phi2));
        return new double[]{Math.toDegrees(phi2), Math.toDegrees(lambda2)};
    }

    static double angleBetween(double bearing1, double bearing2) {
        double d = Math.abs(bearing1 - bearing2) % 360;
        return d > 180 ? 360 - d : d;
    }

    static String compass(double bearing) {
        String[] names = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        return names[(int) Math.round(bearing / 45) % 8];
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
