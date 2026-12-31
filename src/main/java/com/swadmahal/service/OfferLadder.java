package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.PromoCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Outlet offers: a ladder of public offers at every outlet so customers can
 * pick one — "₹29 OFF above ₹149", "₹49 OFF above ₹199" … "₹249 OFF above ₹699"
 * and "% off up to ₹X" — each sized by the profit floor so it holds even
 * for the nearest/farthest typical customer (0.5–5 km). At checkout the
 * floor is applied again with the real cart, so no order goes below the
 * minimum profit. Re-sized every 30 minutes (menu, costs or settings
 * change); paused while the weekly offer budget is used up.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfferLadder {

    public static final String SOURCE = "LADDER";
    /** Flat steps of a set never exceed this many. */
    static final int MAX_FLAT = 3;
    static final int[] PERCENTS = {30, 25, 20, 15, 10};
    static final int MIN_FLAT = 20;

    private final JdbcTemplate jdbc;
    private final PromoCodeRepository promoRepo;
    private final ProfitFloor floor;
    private final DeliveryChargeService delivery;
    private final OutletBrandService outlets;
    private final OfferBudget budget;

    /** One rung: flat (percent 100, cap = ₹ off) or percent (percent, cap). */
    public record Rung(String ruleKey, int percent, int cap, int minOrder) {}

    /**
     * A style of shop offers. Sets rotate daily (business day starts 4 am IST) so
     * we can see which brings more orders; every amount is still sized by the
     * profit floor. [flat]: minimums for "₹X OFF above ₹Y"; [pct]: minimums for
     * "N% OFF up to ₹Z".
     */
    public record Variant(String name, String label, String description, int[] flat, int[] pct) {}

    public static final List<Variant> VARIANTS = List.of(
            new Variant("A", "Flat steps", "₹X OFF above ₹199 / ₹299 / ₹499", new int[]{199, 299, 499}, new int[]{}),
            new Variant("B", "Low entry", "₹X OFF above ₹159 / ₹249 / ₹399 — easier to reach", new int[]{159, 249, 399}, new int[]{}),
            new Variant("C", "Percent", "N% OFF above ₹199 and ₹349, ₹X OFF above ₹499", new int[]{499}, new int[]{199, 349}));

    static Variant variant(String name) {
        return VARIANTS.stream().filter(v -> v.name().equals(name)).findFirst().orElse(VARIANTS.get(0));
    }

    /** The business day (4 am IST to 4 am) a moment belongs to. */
    static java.time.LocalDate businessDay(java.time.LocalDateTime istTime) {
        return istTime.minusHours(4).toLocalDate();
    }

    /** Set shown on [day]: rotating through A/B/C, or the fixed one when rotation is off. */
    Variant variantFor(java.time.LocalDate day) {
        if (!rotationOn()) return variant(fixedVariant());
        return VARIANTS.get((int) Math.floorMod(day.toEpochDay(), VARIANTS.size()));
    }

    public Variant today() {
        return variantFor(businessDay(java.time.LocalDateTime.now(FunnelService.IST)));
    }

    public boolean rotationOn() {
        try {
            Boolean b = jdbc.queryForObject("SELECT ladder_rotation FROM profit_floor_config WHERE id = 1", Boolean.class);
            return b == null || b;
        } catch (Exception e) {
            return true;
        }
    }

    String fixedVariant() {
        try {
            String v = jdbc.queryForObject("SELECT ladder_variant FROM profit_floor_config WHERE id = 1", String.class);
            return v == null ? "A" : v;
        } catch (Exception e) {
            return "A";
        }
    }

    /** Rotation on/off; [fixed] = the set to keep showing while it's off. Re-sizes right away. */
    public void setRotation(Boolean on, String fixed) {
        if (on != null) jdbc.update("UPDATE profit_floor_config SET ladder_rotation = ? WHERE id = 1", on);
        if (fixed != null) jdbc.update("UPDATE profit_floor_config SET ladder_variant = ? WHERE id = 1", variant(fixed).name());
        sync();
    }

    @jakarta.annotation.PostConstruct
    void initRotation() {
        try {
            // Rotated sets add "B:"/"C:" to the key: "L:oye-tandoors:B:F159" is 21 characters,
            // which broke every sync while the column was VARCHAR(20).
            jdbc.execute("ALTER TABLE promo_codes MODIFY COLUMN rule_key VARCHAR(64) NULL");
        } catch (Exception e) {
            log.warn("[OfferLadder] could not widen promo_codes.rule_key: {}", e.toString());
        }
        try {
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS ladder_rotation BOOLEAN NOT NULL DEFAULT TRUE");
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS ladder_variant VARCHAR(2) NOT NULL DEFAULT 'A'");
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS ladder_days (
                      day DATE PRIMARY KEY,
                      variant VARCHAR(2) NOT NULL
                    ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        } catch (Exception e) {
            log.warn("[OfferLadder] rotation setup: {}", e.toString());
        }
    }

    /**
     * How each set did, over the days it was shown (last [days] days): visitors
     * (app opens), online orders, orders that used a shop offer, sales, discount.
     */
    public List<Map<String, Object>> results(int days) {
        java.time.LocalDate from = businessDay(java.time.LocalDateTime.now(FunnelService.IST)).minusDays(days);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Variant v : VARIANTS) {
            List<java.time.LocalDate> shown = jdbc.queryForList(
                    "SELECT day FROM ladder_days WHERE variant = ? AND day >= ? ORDER BY day", java.time.LocalDate.class, v.name(), from);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("variant", v.name());
            m.put("label", v.label());
            m.put("description", v.description());
            m.put("days", shown.size());
            long visitors = 0, orders = 0, offerOrders = 0;
            double sales = 0, discount = 0;
            for (java.time.LocalDate d : shown) {
                java.time.LocalDateTime start = d.atTime(4, 0), end = start.plusDays(1);
                Long vis = jdbc.queryForObject("SELECT COUNT(DISTINCT visitor_id) FROM funnel_events WHERE stage = 'APP_OPEN' "
                        + "AND created_at >= ? AND created_at < ?", Long.class, start, end);
                visitors += vis == null ? 0 : vis;
                Map<String, Object> r = jdbc.queryForMap("""
                        SELECT COUNT(*) n, COALESCE(SUM(order_amount), 0) sales,
                               SUM(promo_source = 'LADDER') offer_n,
                               COALESCE(SUM(CASE WHEN promo_source = 'LADDER' THEN promo_discount END), 0) disc
                        FROM orders WHERE COALESCE(order_type, 'ONLINE') = 'ONLINE' AND order_status <> 'CANCELLED'
                          AND order_date >= ? AND order_date < ? AND mobile_number <> '9999999999'""", start, end);
                orders += ((Number) r.get("n")).longValue();
                offerOrders += r.get("offer_n") == null ? 0 : ((Number) r.get("offer_n")).longValue();
                sales += ((Number) r.get("sales")).doubleValue();
                discount += ((Number) r.get("disc")).doubleValue();
            }
            m.put("visitors", visitors);
            m.put("orders", orders);
            m.put("offerOrders", offerOrders);
            m.put("sales", Math.round(sales));
            m.put("discount", Math.round(discount));
            m.put("avgOrder", orders == 0 ? 0 : Math.round(sales / orders));
            m.put("ordersPer100Visitors", visitors == 0 ? 0 : Math.round(1000.0 * orders / visitors) / 10.0);
            out.add(m);
        }
        return out;
    }

    public boolean enabled() {
        try {
            Boolean b = jdbc.queryForObject("SELECT ladder_enabled FROM profit_floor_config WHERE id = 1", Boolean.class);
            return b == null || b;
        } catch (Exception e) {
            return true;
        }
    }

    public void setEnabled(boolean on) {
        jdbc.update("UPDATE profit_floor_config SET ladder_enabled = ? WHERE id = 1", on);
        sync();
    }

    @Scheduled(initialDelay = 60_000L, fixedDelay = 30 * 60_000L)
    public void tick() {
        try {
            sync();
        } catch (Exception e) {
            log.warn("[OfferLadder] sync failed: {}", e.toString());
        }
    }

    /** Rider pay not covered by the customer's fee, worst case over 0.5–5 km. */
    double worstDeliveryGap() {
        DeliveryChargeService.Settings s = delivery.settings();
        double worst = 0;
        for (double km = 0.5; km <= 5.0001; km += 0.5) {
            double charge = !s.enabled() || km <= s.freeKm() ? 0 : Math.ceil(km - s.freeKm()) * s.perKmRate();
            worst = Math.max(worst, delivery.riderFeeFor(km) - charge);
        }
        return worst;
    }

    /**
     * ₹ off an order of [v] can carry for a regular customer:
     * min(margin − gap − keepPct of v, capPct of v − gap). Public offers are sized
     * for regulars (the strictest floor); first and early orders may get more at checkout.
     */
    static double allow(double v, double ratio, double gap, int keepPct, int capPct) {
        return Math.min(v * ratio - gap - v * keepPct / 100.0, v * capPct / 100.0 - gap);
    }

    /** The rungs for an outlet with margin share [ratio] (set A). */
    static List<Rung> rungs(String outletId, double ratio, double gap, int minProfit, int capPct) {
        return rungs(outletId, ratio, gap, minProfit, capPct, VARIANTS.get(0));
    }

    /** The rungs of set [v] for an outlet with margin share [ratio]. */
    static List<Rung> rungs(String outletId, double ratio, double gap, int minProfit, int capPct, Variant v) {
        List<Rung> out = new ArrayList<>();
        if (ratio <= 0.05) return out;
        String key = "L:" + outletId.substring(0, Math.min(12, outletId.length())) + ":"
                + (v.name().equals("A") ? "" : v.name() + ":");
        // "N% OFF up to ₹Z" rungs of this set, capped where a ₹699 order still fits.
        int pctCap = nine(allow(699, ratio, gap, minProfit, capPct));
        int lastPct = 0;
        for (int min : v.pct()) {
            Rung r = percent(key, ratio, gap, minProfit, capPct, pctCap, min);
            if (r != null && r.percent() > lastPct) {
                out.add(new Rung(key + "P" + min, r.percent(), r.cap(), min));
                lastPct = r.percent();
            }
        }
        int last = 0;
        for (int min : v.flat()) {
            if (out.size() >= MAX_FLAT) break;
            int off = nine(allow(min, ratio, gap, minProfit, capPct));
            if (off < MIN_FLAT || off <= last + 9) continue;
            out.add(new Rung(key + "F" + min, 100, off, min));
            last = off;
        }
        return out;
    }

    private static Rung percent(String key, double ratio, double gap, int minProfit, int capPct, int cap, int min) {
        if (cap < MIN_FLAT) return null;
        for (int pct : PERCENTS) {
            double capStart = cap * 100.0 / pct;
            if (pct * min / 100.0 <= allow(min, ratio, gap, minProfit, capPct)
                    && capStart >= min && cap <= allow(capStart, ratio, gap, minProfit, capPct)) {
                return new Rung(key + "P" + pct, pct, cap, min);
            }
        }
        return null;
    }

    /** Round down to a price that ends in 9 (₹56 → ₹49, ₹75 → ₹69). */
    static int nine(double v) {
        int n = (int) Math.floor(v);
        if (n < 9) return 0;
        return n % 10 == 9 ? n : (n / 10) * 10 - 1;
    }

    /** What the ladder should be right now, per outlet id. */
    public Map<String, List<Rung>> desired() {
        Map<String, List<Rung>> out = new LinkedHashMap<>();
        double gap = worstDeliveryGap();
        ProfitFloor.Settings s = floor.settings();
        Map<String, Double> ratio = floor.marginRatio();
        Variant v = today();
        for (OutletBrandService.Outlet o : outlets.active()) {
            out.put(o.id(), rungs(o.id(), ratio.getOrDefault(o.id(), 0.0), gap, floor.policy().regularKeepPct(),
                    s.maxDiscountPct(), v));
        }
        return out;
    }

    public synchronized void sync() {
        boolean on = enabled() && !budget.status().usedUp();
        if (on) {
            // Remember which set ran on which day, for the results.
            try {
                jdbc.update("INSERT INTO ladder_days (day, variant) VALUES (?, ?) ON DUPLICATE KEY UPDATE variant = VALUES(variant)",
                        businessDay(java.time.LocalDateTime.now(FunnelService.IST)), today().name());
            } catch (Exception e) {
                log.debug("[OfferLadder] could not log today's set: {}", e.toString());
            }
        }
        Map<String, Rung> want = new LinkedHashMap<>();
        Map<String, String> outletOf = new LinkedHashMap<>();
        if (on) {
            desired().forEach((outlet, rs) -> rs.forEach(r -> { want.put(r.ruleKey(), r); outletOf.put(r.ruleKey(), outlet); }));
        }
        // Existing rungs: keep if unchanged, else retire (kept for the report) or pause.
        for (PromoCode p : promoRepo.findAll()) {
            if (!SOURCE.equals(p.getSource()) || p.getRuleKey() == null || !p.getRuleKey().startsWith("L:")
                    || p.getRuleKey().startsWith("L:x")) continue;
            Rung r = want.get(p.getRuleKey());
            if (r != null && r.percent() == p.getDiscountPercent() && r.cap() == p.getCapRupees()
                    && r.minOrder() == p.getMinOrderValue()) {
                if (!Boolean.TRUE.equals(p.getActive())) { p.setActive(true); promoRepo.save(p); }
                want.remove(p.getRuleKey());
                continue;
            }
            p.setActive(false);
            p.setRuleKey("L:x" + p.getId()); // retired: kept for the report; a new code follows if still wanted
            promoRepo.save(p);
        }
        for (Rung r : want.values()) {
            String outlet = outletOf.get(r.ruleKey());
            PromoCode p = new PromoCode();
            String code = codeName(outlet, r);
            String c = code;
            for (int i = 2; promoRepo.existsByCodeIgnoreCase(c); i++) c = code + i;
            p.setCode(c);
            p.setDiscountPercent(r.percent());
            p.setCapRupees(r.cap());
            p.setMinOrderValue(r.minOrder());
            p.setFreeDelivery(false);
            p.setFirstOrderOnly(false);
            p.setFloorExempt(false);
            p.setActive(true);
            p.setOutletId(outlet);
            p.setSource(SOURCE);
            p.setRuleKey(r.ruleKey());
            promoRepo.save(p);
            log.info("[OfferLadder] {} → {}", outlet, c);
        }
    }

    /** SWD49OFF299, YUM69OFF399, OYE15UPTO99. */
    static String codeName(String outletId, Rung r) {
        String prefix = outletId.replaceAll("[^A-Za-z]", "").toUpperCase();
        prefix = "SWADMAHAL".equals(prefix) ? "SWD" : prefix.substring(0, Math.min(3, prefix.length()));
        return r.percent() >= 100 ? prefix + r.cap() + "OFF" + r.minOrder() : prefix + r.percent() + "UPTO" + r.cap();
    }

    /** Current live rungs per outlet, for the partner app. */
    public Map<String, List<Map<String, Object>>> live() {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        for (PromoCode p : promoRepo.findAllByActiveTrueOrderByCreatedAtDesc()) {
            if (!SOURCE.equals(p.getSource())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.getCode());
            m.put("headline", PromoEligibility.headline(p));
            m.put("minOrder", p.getMinOrderValue());
            out.computeIfAbsent(p.getOutletId(), k -> new ArrayList<>()).add(m);
        }
        out.values().forEach(l -> l.sort(java.util.Comparator.comparingInt(m -> (Integer) m.get("minOrder"))));
        return out;
    }
}
