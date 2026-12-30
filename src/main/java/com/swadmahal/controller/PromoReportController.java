package com.swadmahal.controller;

import com.swadmahal.service.ProfitFloor;
import com.swadmahal.service.FunnelService;
import com.swadmahal.service.OfferBudget;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GET /v1/promo-report?days=30 — every promo that ran and what it brought:
 * orders, sales, discount given, new customers won, and how many came back
 * within 14 days — by kind (AI offers incl. reminders, welcome offers,
 * public codes) and by code, next to orders placed without any promo.
 */
@RestController
@RequiredArgsConstructor
public class PromoReportController {

    private final JdbcTemplate jdbc;
    private final ProfitFloor floor;
    private final OfferBudget offerBudget;
    private final com.swadmahal.service.FreebieService freebies;

    static final String[] KINDS = {"AI offer", "Outlet offer", "Welcome offer", "Promo code", "No promo"};

    @GetMapping("/promo-report")
    public Map<String, Object> report(@RequestParam(defaultValue = "30") int days) {
        days = Math.max(1, Math.min(days, 365));
        LocalDateTime from = LocalDateTime.now(FunnelService.IST).minusDays(days);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT o.order_id, o.mobile_number phone, o.order_amount amount,
                       -- Orders from before promo_discount was saved: estimate from the code's terms.
                       COALESCE(o.promo_discount, CASE
                           WHEN p.discount_percent >= 100 THEN p.cap_rupees
                           WHEN p.discount_percent > 0 THEN LEAST(COALESCE(NULLIF(p.cap_rupees, 0), 99999),
                                o.order_amount * p.discount_percent / (100 - p.discount_percent))
                           ELSE 0 END, 0) discount,
                       o.promo_code code, p.source, p.rule_key, p.first_order_only first_only,
                       (SELECT COUNT(*) FROM orders o2 WHERE o2.mobile_number = o.mobile_number
                          AND o2.order_date < o.order_date AND o2.order_status <> 'CANCELLED') prior,
                       (SELECT COUNT(*) FROM orders o3 WHERE o3.mobile_number = o.mobile_number
                          AND o3.order_date > o.order_date AND o3.order_date <= o.order_date + INTERVAL 14 DAY
                          AND o3.order_status <> 'CANCELLED') came_back
                FROM orders o LEFT JOIN promo_codes p ON p.code = o.promo_code
                WHERE o.order_date >= ? AND o.order_status <> 'CANCELLED'
                  AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE'
                  AND o.mobile_number IS NOT NULL AND o.mobile_number <> 'WALK-IN'""", from);

        Map<String, Acc> byKind = new LinkedHashMap<>();
        for (String k : KINDS) byKind.put(k, new Acc(k));
        Map<String, Acc> byCode = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String code = (String) r.get("code");
            String k0 = kind(code, (String) r.get("source"), (String) r.get("rule_key"));
            Object fo = r.get("first_only");
            boolean firstOnly = Boolean.TRUE.equals(fo) || (fo instanceof Number n && n.intValue() == 1);
            // A first-order code staff made (e.g. WELCOME50) is a welcome offer.
            String kind = "Promo code".equals(k0) && firstOnly ? "Welcome offer" : k0;
            byKind.get(kind).add(r);
            if (code != null && !code.isBlank()) {
                byCode.computeIfAbsent(code, c -> new Acc(c).kind(kind)).add(r);
            }
        }

        // Codes handed out in the period (AI + Promobot personal ones, welcome codes).
        Map<String, Integer> issued = new LinkedHashMap<>();
        jdbc.query("""
                SELECT CASE WHEN rule_key LIKE 'ENGINE:%' THEN 'AI offer' WHEN rule_key LIKE 'W:%' THEN 'Welcome offer'
                            WHEN source = 'PROMOBOT' THEN 'AI offer' WHEN source = 'LADDER' THEN 'Outlet offer' ELSE 'Promo code' END k, COUNT(*) n
                FROM promo_codes WHERE created_at >= ? GROUP BY k""",
                rs -> { issued.put(rs.getString("k"), rs.getInt("n")); }, from);

        List<Map<String, Object>> kinds = new ArrayList<>();
        for (Acc a : byKind.values()) {
            Map<String, Object> m = a.toMap();
            if (!"No promo".equals(a.name)) m.put("codesIssued", issued.getOrDefault(a.name, 0));
            kinds.add(m);
        }
        List<Map<String, Object>> codes = byCode.values().stream()
                .sorted(Comparator.comparingInt((Acc a) -> -a.orders))
                .map(Acc::toMap).toList();

        Acc promo = new Acc("All promos");
        byKind.values().stream().filter(a -> !"No promo".equals(a.name)).forEach(promo::merge);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("totals", promo.toMap());
        out.put("noPromo", byKind.get("No promo").toMap());
        out.put("kinds", kinds);
        out.put("codes", codes);
        out.put("budget", budget());
        try {
            out.put("freebies", freebies.stats(from));
        } catch (Exception ignored) {
            // column not there yet
        }
        Map<String, Object> pf = new LinkedHashMap<>(floor.settings().toMap());
        Map<String, Long> marginPct = new LinkedHashMap<>();
        floor.marginRatio().forEach((k, v) -> marginPct.put(k, Math.round(v * 100)));
        pf.put("marginPct", marginPct);
        pf.put("policy", floor.policy().toMap());
        out.put("profitFloor", pf);
        out.put("payback", payback(from));
        out.put("notes", notes(promo, byKind.get("No promo"), byKind));
        return out;
    }

    /**
     * Earn it back over time: customers whose first app order was in the
     * period — what that first order made (often a small loss, by design),
     * what their later orders have made since, and how many have already
     * paid back. Profit per order is estimated:
     *   food × the kitchen's margin − food discounts − (rider pay − delivery charge paid).
     */
    Map<String, Object> payback(LocalDateTime from) {
        double ratio = floor.marginRatio().getOrDefault(com.swadmahal.service.OutletBrandService.DEFAULT_OUTLET, 0.6);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT o.mobile_number phone, o.order_date d,
                       o.order_amount + COALESCE(o.promo_discount, 0) - COALESCE(o.delivery_charge_waived, 0)
                         + COALESCE(o.referral_discount, 0) + COALESCE(o.points_redeemed, 0) food,
                       COALESCE(o.promo_discount, 0) - COALESCE(o.delivery_charge_waived, 0)
                         + COALESCE(o.referral_discount, 0) + COALESCE(o.points_redeemed, 0) food_discount,
                       COALESCE(o.delivery_fee, 0) - COALESCE(o.delivery_charge, 0) delivery_gap
                FROM orders o
                WHERE o.order_status <> 'CANCELLED' AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE'
                  AND o.mobile_number IS NOT NULL AND o.mobile_number <> 'WALK-IN' AND o.mobile_number <> '9999999999'
                  AND o.mobile_number IN (
                      SELECT f.mobile_number FROM orders f
                      WHERE f.order_status <> 'CANCELLED' AND COALESCE(f.order_type, 'ONLINE') = 'ONLINE'
                      GROUP BY f.mobile_number HAVING MIN(f.order_date) >= ?)
                ORDER BY o.mobile_number, o.order_date""", from);
        int customers = 0, later = 0, paidBack = 0;
        double firstProfit = 0, firstDiscount = 0, laterProfit = 0;
        String current = null;
        double running = 0;
        for (Map<String, Object> r : rows) {
            String phone = String.valueOf(r.get("phone"));
            double profit = num(r.get("food")) * ratio - num(r.get("food_discount")) - num(r.get("delivery_gap"));
            if (!phone.equals(current)) {
                if (current != null && running >= 0) paidBack++;
                current = phone;
                running = 0;
                customers++;
                firstProfit += profit;
                firstDiscount += num(r.get("food_discount"));
            } else {
                later++;
                laterProfit += profit;
            }
            running += profit;
        }
        if (current != null && running >= 0) paidBack++;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("customersWon", customers);
        m.put("firstOrderDiscount", Math.round(firstDiscount));
        m.put("firstOrderProfit", Math.round(firstProfit));
        m.put("laterOrders", later);
        m.put("laterProfit", Math.round(laterProfit));
        m.put("net", Math.round(firstProfit + laterProfit));
        m.put("paidBack", paidBack);
        m.put("marginPct", Math.round(ratio * 100));
        return m;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }

    static String kind(String code, String source, String ruleKey) {
        if (code == null || code.isBlank()) return "No promo";
        if (ruleKey != null && ruleKey.startsWith("ENGINE:")) return "AI offer";
        if (ruleKey != null && ruleKey.startsWith("W:")) return "Welcome offer";
        if ("LADDER".equals(source)) return "Outlet offer";
        // Promobot's reminders now carry the AI's offer; its older fixed-rule codes count here too.
        if ("PROMOBOT".equals(source)) return "AI offer";
        return "Promo code";
    }

    private Map<String, Object> budget() {
        try {
            return offerBudget.status().toMap();
        } catch (Exception e) {
            return new LinkedHashMap<>(Map.of("weeklyBudget", 0, "spentThisWeek", 0));
        }
    }

    private static List<String> notes(Acc promo, Acc none, Map<String, Acc> byKind) {
        List<String> n = new ArrayList<>();
        if (promo.orders == 0) {
            n.add("No orders with a promo in this period yet.");
            return n;
        }
        n.add(String.format("%d orders used a promo: ₹%,.0f in sales for ₹%,.0f of discount (%.1f%% of sales).",
                promo.orders, promo.sales, promo.discount, promo.sales > 0 ? 100 * promo.discount / promo.sales : 0));
        if (promo.newCustomers > 0) {
            n.add(String.format("Promos won %d new customers — ₹%,.0f discount per new customer.",
                    promo.newCustomers, promo.discount / promo.newCustomers));
        }
        if (promo.orders >= 10 && none.orders >= 10) {
            n.add(String.format("Came back within 14 days: %.0f%% after a promo order vs %.0f%% after a full-price order.",
                    promo.cameBackPct(), none.cameBackPct()));
            n.add(String.format("Average order: ₹%.0f with a promo vs ₹%.0f without.", promo.aov(), none.aov()));
        }
        Acc ai = byKind.get("AI offer");
        if (ai.orders > 0) {
            n.add(String.format("AI offers: %d orders, %.1f%% of their sales went on discount.", ai.orders,
                    ai.sales > 0 ? 100 * ai.discount / ai.sales : 0));
        }
        return n;
    }

    static final class Acc {
        final String name;
        String kind;
        int orders, newCustomers, cameBack;
        double sales, discount;
        final java.util.Set<String> customers = new java.util.HashSet<>();

        Acc(String name) { this.name = name; }

        Acc kind(String k) { this.kind = k; return this; }

        void add(Map<String, Object> r) {
            orders++;
            sales += num(r.get("amount"));
            discount += num(r.get("discount"));
            if (num(r.get("prior")) == 0) newCustomers++;
            if (num(r.get("came_back")) > 0) cameBack++;
            customers.add(String.valueOf(r.get("phone")));
        }

        void merge(Acc o) {
            orders += o.orders; sales += o.sales; discount += o.discount;
            newCustomers += o.newCustomers; cameBack += o.cameBack; customers.addAll(o.customers);
        }

        double aov() { return orders == 0 ? 0 : sales / orders; }

        double cameBackPct() { return orders == 0 ? 0 : 100.0 * cameBack / orders; }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            if (kind != null) m.put("kind", kind);
            m.put("orders", orders);
            m.put("customers", customers.size());
            m.put("newCustomers", newCustomers);
            m.put("sales", Math.round(sales));
            m.put("discount", Math.round(discount));
            m.put("discountPctOfSales", sales > 0 ? Math.round(1000 * discount / sales) / 10.0 : 0);
            m.put("avgOrder", Math.round(aov()));
            m.put("cameBackPct", Math.round(cameBackPct()));
            return m;
        }

        private static double num(Object o) {
            return o instanceof Number n ? n.doubleValue() : 0;
        }
    }
}
