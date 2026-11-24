package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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

    @Value("${restaurant.pickup.latitude:22.8875596}")
    private double outletLatitude;

    @Value("${restaurant.pickup.longitude:88.0001278}")
    private double outletLongitude;

    private final MenuConfigRepository menuConfigRepo;

    @Value("${delivery.max-km:12}")
    private double maxKm;


    public record Quote(double distanceKm, double deliveryCharge, double freeKm, double perKmRate,
                        double maxKm, boolean serviceable, boolean chargeEnabled) {}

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
        double km = distanceKm(outletLatitude, outletLongitude, customerLatitude, customerLongitude);
        double roundedKm = Math.round(km * 10) / 10.0;
        Settings s = settings();
        if (reviewer) {
            return new Quote(roundedKm, 0.0, s.freeKm(), s.perKmRate(), maxKm, true, s.enabled());
        }
        boolean serviceable = roundedKm <= maxKm;
        return new Quote(roundedKm, serviceable ? chargeFor(roundedKm, s) : 0.0,
                s.freeKm(), s.perKmRate(), maxKm, serviceable, s.enabled());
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
        return "Sorry, we only deliver within " + (int) maxKm + " km of our outlet in Tarakeswar.";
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
