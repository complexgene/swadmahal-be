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
    // Three clear steps per outlet (customers saw up to 11 offers per outlet — too many).
    // Together with one welcome offer and free delivery, an outlet shows at most 5.
    static final int[] MINIMUMS = {199, 299, 499};
    static final int MAX_FLAT = 3;
    /** "% off" rungs on top of the flat ones — off: the flat steps say the same more simply. */
    static final boolean PERCENT_RUNGS = false;
    static final int[] PCT_MINIMUMS = {149, 199, 249, 299};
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

    /** The rungs for an outlet with margin share [ratio]. */
    static List<Rung> rungs(String outletId, double ratio, double gap, int minProfit, int capPct) {
        List<Rung> out = new ArrayList<>();
        if (ratio <= 0.05) return out;
        String key = "L:" + outletId.substring(0, Math.min(12, outletId.length())) + ":";
        int last = 0;
        for (int min : MINIMUMS) {
            if (out.size() >= MAX_FLAT) break;
            int off = nine(allow(min, ratio, gap, minProfit, capPct));
            if (off < MIN_FLAT || off <= last + 9) continue;
            out.add(new Rung(key + "F" + min, 100, off, min));
            last = off;
        }
        // Percent offers: the biggest % at the lowest minimum where one fits, and the
        // biggest that fits by ₹299 — each capped where a ₹699 order still fits.
        int cap = nine(allow(699, ratio, gap, minProfit, capPct));
        Rung low = null, big = null;
        for (int min : PCT_MINIMUMS) {
            Rung r = percent(key, ratio, gap, minProfit, capPct, cap, min);
            if (r == null) continue;
            if (low == null) low = r;
            if (big == null || r.percent() > big.percent()) big = r;
        }
        if (PERCENT_RUNGS && low != null) out.add(low);
        if (PERCENT_RUNGS && big != null && big.percent() > low.percent()) out.add(big);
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
        for (OutletBrandService.Outlet o : outlets.active()) {
            out.put(o.id(), rungs(o.id(), ratio.getOrDefault(o.id(), 0.0), gap, floor.policy().regularKeepPct(), s.maxDiscountPct()));
        }
        return out;
    }

    public synchronized void sync() {
        boolean on = enabled() && !budget.status().usedUp();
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
