package com.swadmahal.controller;

import com.swadmahal.service.FunnelService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * GET /v1/audit/installs?days=30 — who installed the customer app and on
 * what: one row per install (the app's anonymous device id, first opened),
 * with the platform, and — once they log in — name, phone, distance from
 * the kitchen, orders and spend. Plus totals by platform, signed-in vs
 * guest, ordered vs not, by distance band, and new installs per day.
 *
 * Installs are counted from the app's first open (tracked since app 1.0.3x,
 * late Nov 2026); customers who logged in before that appear from their
 * first login instead.
 */
@RestController
@RequiredArgsConstructor
public class InstallsController {

    private final JdbcTemplate jdbc;

    @Value("${restaurant.pickup.latitude:22.8875596}")
    private double outletLat;
    @Value("${restaurant.pickup.longitude:88.0001278}")
    private double outletLng;

    @GetMapping("/audit/installs")
    public Map<String, Object> installs(@RequestParam(defaultValue = "30") int days) {
        days = Math.max(1, Math.min(days, 365));
        LocalDateTime from = LocalDate.now(FunnelService.IST).minusDays(days - 1L).atStartOfDay();

        // One row per device: first/last open, latest platform and phone seen.
        Map<String, Map<String, Object>> devices = new LinkedHashMap<>();
        jdbc.query("""
                SELECT visitor_id, MIN(created_at) first_seen, MAX(created_at) last_seen,
                       COUNT(DISTINCT day) active_days,
                       SUBSTRING_INDEX(GROUP_CONCAT(platform ORDER BY created_at DESC), ',', 1) platform,
                       SUBSTRING_INDEX(GROUP_CONCAT(phone ORDER BY created_at DESC), ',', 1) phone
                FROM funnel_events GROUP BY visitor_id""", rs -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("deviceId", rs.getString("visitor_id"));
            d.put("firstSeen", rs.getTimestamp("first_seen").toLocalDateTime());
            d.put("lastSeen", rs.getTimestamp("last_seen").toLocalDateTime());
            d.put("activeDays", rs.getInt("active_days"));
            d.put("platform", norm(rs.getString("platform")));
            d.put("phone", blankToNull(rs.getString("phone")));
            devices.put(rs.getString("visitor_id"), d);
        });

        // Customers: name, signup, platform from push registration, orders, default address.
        Map<String, Map<String, Object>> customers = new HashMap<>();
        jdbc.query("""
                SELECT c.phone, c.name, c.created_at, t.platform,
                       (SELECT COUNT(*) FROM orders o WHERE o.mobile_number = c.phone AND o.order_status <> 'CANCELLED'
                          AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE') orders,
                       (SELECT COALESCE(SUM(o.order_amount), 0) FROM orders o WHERE o.mobile_number = c.phone
                          AND o.order_status <> 'CANCELLED' AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE') spent,
                       (SELECT MAX(o.order_date) FROM orders o WHERE o.mobile_number = c.phone AND o.order_status <> 'CANCELLED') last_order,
                       (SELECT a.full_address FROM customer_addresses a WHERE a.mobile_number = c.phone
                          ORDER BY a.is_default DESC, a.id DESC LIMIT 1) address,
                       (SELECT a.latitude FROM customer_addresses a WHERE a.mobile_number = c.phone
                          ORDER BY a.is_default DESC, a.id DESC LIMIT 1) lat,
                       (SELECT a.longitude FROM customer_addresses a WHERE a.mobile_number = c.phone
                          ORDER BY a.is_default DESC, a.id DESC LIMIT 1) lng
                FROM customers c LEFT JOIN customer_fcm_tokens t ON t.mobile_number COLLATE utf8mb4_uca1400_ai_ci = c.phone
                WHERE c.phone REGEXP '^[6-9][0-9]{9}$' AND c.phone <> '9999999999'""", rs -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", blankToNull(rs.getString("name")));
            c.put("signedUp", rs.getTimestamp("created_at").toLocalDateTime());
            c.put("platform", norm(rs.getString("platform")));
            c.put("orders", rs.getInt("orders"));
            c.put("spent", Math.round(rs.getDouble("spent")));
            Timestamp lo = rs.getTimestamp("last_order");
            c.put("lastOrder", lo == null ? null : lo.toLocalDateTime().toString());
            c.put("address", shortAddress(rs.getString("address")));
            Object lat = rs.getObject("lat"), lng = rs.getObject("lng");
            if (lat instanceof Number a && lng instanceof Number b && a.doubleValue() != 0) {
                c.put("km", Math.round(km(outletLat, outletLng, a.doubleValue(), b.doubleValue()) * 10) / 10.0);
            }
            customers.put(rs.getString("phone"), c);
        });

        // Rows: every device, plus customers who never sent an app-open (logged in before tracking).
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> phonesSeen = new HashSet<>();
        for (Map<String, Object> d : devices.values()) {
            String phone = (String) d.get("phone");
            Map<String, Object> row = new LinkedHashMap<>(d);
            if (phone != null && customers.containsKey(phone)) {
                Map<String, Object> c = customers.get(phone);
                row.putAll(c);
                if (d.get("platform") != null) row.put("platform", d.get("platform"));
                phonesSeen.add(phone);
            }
            rows.add(row);
        }
        customers.forEach((phone, c) -> {
            if (phonesSeen.contains(phone)) return;
            Map<String, Object> row = new LinkedHashMap<>(c);
            row.put("phone", phone);
            row.put("firstSeen", c.get("signedUp"));
            row.put("beforeTracking", true);
            rows.add(row);
        });
        for (Map<String, Object> r : rows) {
            if (r.get("platform") == null) r.put("platform", "unknown");
        }
        rows.sort(Comparator.comparing((Map<String, Object> r) -> (LocalDateTime) r.get("firstSeen")).reversed());

        // Totals.
        Map<String, Integer> byPlatform = new TreeMap<>(), newByPlatform = new TreeMap<>(), bands = new LinkedHashMap<>();
        for (String b : new String[]{"0–2 km", "2–4 km", "4–6 km", "6+ km", "No address"}) bands.put(b, 0);
        int signedIn = 0, ordered = 0, newTotal = 0;
        Map<LocalDate, Map<String, Integer>> daily = new TreeMap<>();
        for (int i = 0; i < days; i++) daily.put(from.toLocalDate().plusDays(i), new TreeMap<>());
        for (Map<String, Object> r : rows) {
            String p = (String) r.get("platform");
            byPlatform.merge(p, 1, Integer::sum);
            if (r.get("phone") != null) signedIn++;
            if (r.get("orders") instanceof Integer n && n > 0) ordered++;
            LocalDateTime first = (LocalDateTime) r.get("firstSeen");
            if (!first.isBefore(from)) {
                newTotal++;
                newByPlatform.merge(p, 1, Integer::sum);
                Map<String, Integer> day = daily.get(first.toLocalDate());
                if (day != null) day.merge(p, 1, Integer::sum);
            }
            if (r.get("phone") != null) {
                Object k = r.get("km");
                String band = !(k instanceof Double km) ? "No address" : km < 2 ? "0–2 km" : km < 4 ? "2–4 km" : km < 6 ? "4–6 km" : "6+ km";
                bands.merge(band, 1, Integer::sum);
            }
        }
        for (Map<String, Object> r : rows) {
            r.put("firstSeen", r.get("firstSeen").toString());
            if (r.get("lastSeen") != null) r.put("lastSeen", r.get("lastSeen").toString());
            r.remove("signedUp");
        }
        List<Map<String, Object>> dailyOut = new ArrayList<>();
        daily.forEach((d, m) -> dailyOut.add(Map.of("date", d.toString(), "byPlatform", m)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("total", rows.size());
        out.put("byPlatform", byPlatform);
        out.put("signedIn", signedIn);
        out.put("guests", rows.size() - signedIn);
        out.put("ordered", ordered);
        out.put("newInPeriod", newTotal);
        out.put("newByPlatform", newByPlatform);
        out.put("distance", bands);
        out.put("daily", dailyOut);
        out.put("installs", rows.size() > 500 ? rows.subList(0, 500) : rows);
        return out;
    }

    static String norm(String p) {
        if (p == null || p.isBlank()) return null;
        p = p.trim().toLowerCase();
        return p.startsWith("ios") ? "ios" : p.startsWith("android") ? "android" : p;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** First two parts of the address, e.g. "Near Station Road, Dhaniakhali". */
    static String shortAddress(String a) {
        if (a == null || a.isBlank()) return null;
        String[] parts = a.split(",");
        String s = parts.length >= 2 ? parts[0].trim() + ", " + parts[1].trim() : a.trim();
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    static double km(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double x = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(x), Math.sqrt(1 - x));
    }
}
