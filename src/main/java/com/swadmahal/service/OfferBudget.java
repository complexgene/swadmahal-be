package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Offer budget as a share of gross sales: over the last 7 days, everything
 * given away in offers (code discounts + waived delivery, all kinds of
 * codes, plus the food cost of freebies) may be at most budget_pct % of gross online sales (what the
 * orders were worth before offers) — never less than the minimum weekly
 * ₹ (weekly_budget), so a slow week can still win new customers.
 * Promobot and the AI offers stop handing out new codes once it's used up;
 * codes already given keep working. Same numbers as the promo brain.
 */
@Service
@RequiredArgsConstructor
public class OfferBudget {

    public static final int WINDOW_DAYS = 7;
    public static final double DEFAULT_PCT = 20.0;

    private final JdbcTemplate jdbc;

    public record Status(double pct, int minimum, double grossSales, int budget, int spent) {
        public boolean usedUp() { return budget > 0 && spent >= budget; }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("budgetPct", pct);
            m.put("minWeeklyBudget", minimum);
            m.put("grossSales7d", Math.round(grossSales));
            m.put("weeklyBudget", budget);
            m.put("spentThisWeek", spent);
            return m;
        }
    }

    /** max(minimum, pct × gross sales); pct = 0 → just the minimum. */
    public static int budget(double pct, int minimum, double grossSales) {
        return (int) Math.round(Math.max(minimum, pct / 100.0 * grossSales));
    }

    public Status status() {
        Map<String, Object> s = jdbc.queryForMap("SELECT weekly_budget, budget_pct FROM promobot_settings WHERE id = 1");
        int minimum = ((Number) s.get("weekly_budget")).intValue();
        double pct = s.get("budget_pct") == null ? DEFAULT_PCT : ((Number) s.get("budget_pct")).doubleValue();
        Timestamp from = Timestamp.valueOf(LocalDateTime.now(FunnelService.IST).minusDays(WINDOW_DAYS));
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT COALESCE(SUM(order_amount + COALESCE(promo_discount, 0)), 0) gross,
                       COALESCE(SUM(CASE WHEN promo_code IS NOT NULL THEN COALESCE(promo_discount, 0) ELSE 0 END)
                                + SUM(COALESCE(freebie_cost, 0)), 0) spent
                FROM orders WHERE order_date >= ? AND order_status <> 'CANCELLED'
                  AND COALESCE(order_type, 'ONLINE') = 'ONLINE'""", from);
        double gross = ((Number) r.get("gross")).doubleValue();
        int spent = (int) Math.round(((Number) r.get("spent")).doubleValue());
        return new Status(pct, minimum, gross, budget(pct, minimum, gross), spent);
    }
}
