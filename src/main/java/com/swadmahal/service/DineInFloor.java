package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dine-in floor for every promo code: after the code's discount and the
 * delivery cost the restaurant absorbs, an online order must still bring in
 * at least the dine-in price of its items.
 *
 * Per outlet, "room" = how far online prices (after the online menu discount
 * and mark-up) sit above dine-in prices, as a share of the online price,
 * weighted by what sold online in the last 60 days. The ₹ a code may give on
 * an order = Σ room × that outlet's items − the rider cost the delivery fee
 * doesn't cover. Same numbers as the AI offers service (promo brain) uses.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DineInFloor {

    private final JdbcTemplate jdbc;

    private volatile Snapshot cached;

    record Snapshot(Map<String, Double> room, double deliveryGap, boolean enabled, long at) {}

    /** ₹ of discount (incl. waived delivery) this cart can carry, or +∞ when the floor is off. */
    public double allowance(double total, Map<String, Double> outletTotals) {
        Snapshot s = snapshot();
        if (!s.enabled()) return Double.POSITIVE_INFINITY;
        return allowance(s.room(), s.deliveryGap(), total, outletTotals);
    }

    static double allowance(Map<String, Double> room, double deliveryGap, double total, Map<String, Double> outletTotals) {
        Map<String, Double> parts = outletTotals == null || outletTotals.isEmpty()
                ? Map.of("swadmahal", total) // old app: assume the main outlet
                : outletTotals;
        double r = 0;
        for (Map.Entry<String, Double> e : parts.entrySet()) {
            r += room.getOrDefault(e.getKey(), 0.0) / 100.0 * e.getValue();
        }
        return r - deliveryGap;
    }

    public Map<String, Double> roomPct() {
        return snapshot().room();
    }

    public double deliveryGap() {
        return snapshot().deliveryGap();
    }

    private Snapshot snapshot() {
        Snapshot s = cached;
        if (s != null && System.currentTimeMillis() - s.at() < 10 * 60_000L) return s;
        try {
            s = load();
        } catch (Exception e) {
            log.warn("[DineInFloor] could not load, floor off for now: {}", e.toString());
            s = new Snapshot(Map.of(), 0, false, System.currentTimeMillis() - 9 * 60_000L);
        }
        cached = s;
        return s;
    }

    private Snapshot load() {
        boolean enabled = true;
        try {
            Boolean v = jdbc.queryForObject("SELECT dine_in_floor FROM promo_engine_config WHERE id = 1", Boolean.class);
            enabled = v == null || v;
        } catch (Exception ignored) {
            // table not there yet → floor on
        }
        Map<String, Object> c = jdbc.queryForList("SELECT * FROM menu_config ORDER BY id LIMIT 1").stream()
                .findFirst().orElse(Map.of());
        double dineMult = (1 + pct(c, "global_markup_percent")) * (1 - pct(c, "global_discount_percent"));
        double onlineMult = (1 + pct(c, "online_global_markup_percent")) * (1 - pct(c, "online_global_discount_percent"));
        Map<String, Double> sold = new HashMap<>();
        jdbc.query("""
                SELECT oi.product_id pid, SUM(oi.quantity) q FROM order_items oi
                JOIN orders o ON o.order_id = oi.order_id
                WHERE o.order_date >= ? AND o.order_status <> 'CANCELLED' AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE'
                GROUP BY oi.product_id""",
                rs -> { sold.put(String.valueOf(rs.getString("pid")), rs.getDouble("q")); },
                LocalDateTime.now(FunnelService.IST).minusDays(60));
        Map<String, double[]> acc = new HashMap<>();
        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, COALESCE(outlet_id, 'swadmahal') outlet, base_price, online_price, item_discount_percent
                FROM menu_items WHERE active = 1 AND available_online = 1""");
        for (Map<String, Object> r : items) {
            double item = 1 - num(r.get("item_discount_percent")) / 100.0;
            double base = num(r.get("base_price"));
            double dine = base * dineMult * item;
            double online = (r.get("online_price") != null ? num(r.get("online_price")) : base) * onlineMult * item;
            double w = 1.0 + sold.getOrDefault(String.valueOf(r.get("id")), 0.0);
            double[] a = acc.computeIfAbsent(String.valueOf(r.get("outlet")), k -> new double[2]);
            a[0] += w * (online - dine);
            a[1] += w * online;
        }
        Map<String, Double> room = new HashMap<>();
        acc.forEach((k, a) -> room.put(k, a[1] > 0 ? Math.round(1000 * a[0] / a[1]) / 10.0 : 0.0));
        boolean chargeOn = !(c.get("delivery_charge_enabled") instanceof Boolean b) || b;
        double km = c.get("rider_base_km") != null ? num(c.get("rider_base_km")) : 3;
        double fee = chargeOn ? Math.max(0, km - num(c.get("delivery_free_km"))) * num(c.get("delivery_per_km_rate")) : 0;
        double gap = Math.max(0, num(c.get("rider_base_fee")) - fee);
        return new Snapshot(room, gap, enabled, System.currentTimeMillis());
    }

    private static double pct(Map<String, Object> c, String k) {
        return num(c.get(k)) / 100.0;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }
}
