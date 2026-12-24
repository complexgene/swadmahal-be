package com.swadmahal.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GET /v1/orders/{orderId}/rider-location — where the order's rider is right
 * now and roughly how long until they reach the restaurant (ASSIGNED) or the
 * customer (PICKED_UP). The rider app posts its position every few seconds
 * to the rider backend, which keeps it on the shared riders table.
 */
@RestController
@RequiredArgsConstructor
public class RiderTrackController {

    /** Town roads aren't straight lines, and bikes average ~18 km/h with stops. */
    static final double ROAD_FACTOR = 1.35;
    static final double KMPH = 18.0;

    private final JdbcTemplate jdbc;

    @GetMapping("/orders/{orderId}/rider-location")
    public ResponseEntity<?> riderLocation(@PathVariable String orderId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT o.order_status status, o.rider_name, o.rider_phone,
                       o.pickup_latitude plat, o.pickup_longitude plng,
                       o.delivery_latitude dlat, o.delivery_longitude dlng,
                       r.name rname, r.phone rphone, r.last_latitude lat, r.last_longitude lng,
                       TIMESTAMPDIFF(SECOND, r.location_updated_at, NOW()) age
                FROM orders o LEFT JOIN riders r ON r.id = o.rider_id
                WHERE o.order_id = ?""", orderId);
        if (rows.isEmpty()) return ResponseEntity.notFound().build();
        Map<String, Object> r = rows.get(0);
        String status = String.valueOf(r.get("status"));
        boolean live = "ASSIGNED".equals(status) || "PICKED_UP".equals(status);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", status);
        out.put("riderName", first(r.get("rider_name"), r.get("rname")));
        out.put("riderPhone", first(r.get("rider_phone"), r.get("rphone")));
        out.put("pickup", point(r.get("plat"), r.get("plng")));
        out.put("drop", point(r.get("dlat"), r.get("dlng")));
        // Only while the rider is on this order — no tracking after delivery.
        Map<String, Double> rider = live ? point(r.get("lat"), r.get("lng")) : null;
        out.put("rider", rider);
        out.put("locationAgeSeconds", live && r.get("age") instanceof Number n ? n.longValue() : null);
        Map<String, Double> target = "PICKED_UP".equals(status) ? point(r.get("dlat"), r.get("dlng"))
                : point(r.get("plat"), r.get("plng"));
        out.put("heading", "PICKED_UP".equals(status) ? "CUSTOMER" : "RESTAURANT");
        if (rider != null && target != null) {
            double km = km(rider.get("lat"), rider.get("lng"), target.get("lat"), target.get("lng"));
            out.put("distanceKm", Math.round(km * ROAD_FACTOR * 10) / 10.0);
            out.put("etaMinutes", etaMinutes(km));
        }
        return ResponseEntity.ok(out);
    }

    static int etaMinutes(double straightKm) {
        if (straightKm < 0.08) return 0; // at the door
        return (int) Math.max(1, Math.ceil(straightKm * ROAD_FACTOR / KMPH * 60));
    }

    static double km(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static Map<String, Double> point(Object lat, Object lng) {
        if (!(lat instanceof Number a) || !(lng instanceof Number b)) return null;
        if (a.doubleValue() == 0 && b.doubleValue() == 0) return null;
        return Map.of("lat", a.doubleValue(), "lng", b.doubleValue());
    }

    private static String first(Object a, Object b) {
        if (a != null && !String.valueOf(a).isBlank()) return String.valueOf(a);
        return b != null ? String.valueOf(b) : null;
    }
}
