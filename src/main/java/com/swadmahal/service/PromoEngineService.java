package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.PromoCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The offer banner on each outlet card. Logged-in customers get the promo
 * brain's pick for that outlet (a personal code that counts only that
 * outlet's items, valid till midnight); everything else falls back to the
 * best public / Promobot offer that works at that outlet.
 */
@Service
@RequiredArgsConstructor
public class PromoEngineService {

    static final String CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final Random RANDOM = new SecureRandom();

    private final PromoBrainClient brain;
    private final PromoEligibility eligibility;
    private final PromoCodeRepository promoRepo;
    private final OutletBrandService outlets;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** outletId → offer (same shape as /promo-codes/for-me rows, plus "ai"). */
    public Map<String, Map<String, Object>> outletOffers(String phone) {
        return outletOffers(phone, null);
    }

    public Map<String, Map<String, Object>> outletOffers(String phone, String platform) {
        List<String> ids = outlets.active().stream().map(OutletBrandService.Outlet::id).toList();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (phone == null) {
            // Not signed in: each outlet's first-order welcome offer.
            for (PromoCode w : welcomeCodes(platform)) {
                Map<String, Object> row = row(w);
                row.put("personal", false);
                row.put("firstOrderOnly", true);
                row.put("expiresAt", null);
                row.put("welcome", true);
                out.put(w.getOutletId(), row);
            }
        }
        if (phone != null) {
            Map<String, Object> decided = brain.decide(phone, ids);
            if (decided != null && decided.get("offers") instanceof List<?> list) {
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> m) || "NONE".equals(m.get("kind"))) continue;
                    PromoCode code = codeFor(phone, m);
                    if (code == null || eligibility.reject(code, phone, Double.MAX_VALUE / 4, Map.of(code.getOutletId(), Double.MAX_VALUE / 4)) != null) continue;
                    Map<String, Object> row = row(code);
                    row.put("ai", true);
                    out.put(code.getOutletId(), row);
                }
            }
        }
        List<Map<String, Object>> fallback = eligibility.offersFor(phone);
        for (String id : ids) {
            if (out.containsKey(id)) continue;
            fallback.stream()
                    .filter(f -> f.get("outletId") == null || id.equals(f.get("outletId")))
                    .filter(f -> fitsFloor(id, f))
                    .findFirst()
                    .ifPresent(f -> out.put(id, f));
        }
        return out;
    }

    /**
     * The AI's offer for a Promobot reminder (cart left, lapsed, second
     * order): today's personal code at the outlet this customer last ordered
     * from, else their best one today. Null when the AI has nothing for them
     * (AI offers off, budget used, or no outlet's orders can carry a discount).
     */
    public PromoCode reminderOffer(String phone) {
        List<String> ids = outlets.active().stream().map(OutletBrandService.Outlet::id).toList();
        Map<String, Object> decided = brain.decide(phone, ids);
        if (decided == null || !(decided.get("offers") instanceof List<?> list)) return null;
        List<PromoCode> codes = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m) || "NONE".equals(m.get("kind"))) continue;
            PromoCode code = codeFor(phone, m);
            if (code != null && eligibility.reject(code, phone, Double.MAX_VALUE / 4,
                    Map.of(code.getOutletId(), Double.MAX_VALUE / 4)) == null) codes.add(code);
        }
        if (codes.isEmpty()) return null;
        String last = lastOutlet(phone);
        return codes.stream().filter(c -> c.getOutletId().equals(last)).findFirst()
                .orElseGet(() -> codes.stream().max(java.util.Comparator.comparingInt(PromoCode::getCapRupees)).get());
    }

    private String lastOutlet(String phone) {
        try {
            List<String> r = jdbc.queryForList("""
                    SELECT COALESCE(oi.outlet_id, 'swadmahal') FROM orders o JOIN order_items oi ON oi.order_id = o.order_id
                    WHERE o.mobile_number = ? AND o.order_status <> 'CANCELLED' ORDER BY o.order_date DESC LIMIT 1""",
                    String.class, phone);
            return r.isEmpty() ? null : r.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    public String outletName(String id) {
        return outlets.active().stream().filter(o -> o.id().equals(id)).map(OutletBrandService.Outlet::name)
                .findFirst().orElse("Swadmahal");
    }

    private volatile Map<String, Object[]> welcomeCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** The engine's welcome (first-order) codes, one per outlet that can carry
     *  an offer; refreshed from the brain at most every 10 minutes. */
    List<PromoCode> welcomeCodes(String platform) {
        String tag = "ios".equalsIgnoreCase(platform) ? "ios" : "all";
        Object[] hit = welcomeCache.get(tag);
        if (hit != null && System.currentTimeMillis() - (long) hit[0] < 10 * 60_000L) {
            @SuppressWarnings("unchecked") List<PromoCode> codes = (List<PromoCode>) hit[1];
            return codes;
        }
        List<PromoCode> codes = new ArrayList<>();
        Map<String, Object> w = brain.welcome(platform);
        if (w != null && w.get("offers") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    PromoCode c = syncWelcome(tag, m);
                    if (c != null) codes.add(c);
                }
            }
        }
        welcomeCache.put(tag, new Object[]{System.currentTimeMillis(), codes});
        return codes;
    }

    /** Create/update/switch off the public welcome code for one outlet. */
    synchronized PromoCode syncWelcome(String tag, Map<?, ?> m) {
        String outletId = String.valueOf(m.get("outletId"));
        // rule_key is VARCHAR(20): "W:<outlet>:<a|i>"
        String ruleKey = "W:" + outletId.substring(0, Math.min(15, outletId.length())) + ":" + tag.charAt(0);
        PromoCode p = promoRepo.findFirstByRuleKey(ruleKey).orElse(null);
        if ("NONE".equals(m.get("kind"))) {
            if (p != null && Boolean.TRUE.equals(p.getActive())) {
                p.setActive(false);
                promoRepo.save(p);
            }
            return null;
        }
        boolean fd = "FREE_DELIVERY".equals(m.get("kind"));
        int percent = num(m.get("percent")), cap = num(m.get("cap")), min = num(m.get("minOrder"));
        if (p != null && (p.getDiscountPercent() != (fd ? 0 : percent) || p.getCapRupees() != (fd ? 0 : cap)
                || Boolean.TRUE.equals(p.getFreeDelivery()) != fd)) {
            // The deal changed and the code's name says the old one: retire it
            // (kept as a welcome code for the report) and make a new one.
            p.setActive(false);
            p.setRuleKey("W:x" + p.getId());
            promoRepo.save(p);
            p = null;
        }
        if (p == null) {
            p = new PromoCode();
            String prefix = outletId.replaceAll("[^A-Za-z]", "").toUpperCase();
            prefix = "SWADMAHAL".equals(prefix) ? "SWD" : prefix.substring(0, Math.min(3, prefix.length()));
            String code = prefix + "WELCOME" + (fd ? "FD" : percent >= 100 ? String.valueOf(cap) : percent + "P")
                    + ("ios".equals(tag) ? "I" : "");
            while (promoRepo.existsByCodeIgnoreCase(code)) code = code + CODE_CHARS.charAt(RANDOM.nextInt(CODE_CHARS.length()));
            p.setCode(code);
            p.setRuleKey(ruleKey);
            p.setSource(PromobotService.SOURCE);
            p.setOutletId(outletId);
            p.setFirstOrderOnly(true);
        }
        p.setDiscountPercent(fd ? 0 : percent);
        p.setCapRupees(fd ? 0 : cap);
        p.setMinOrderValue(min);
        p.setFreeDelivery(fd);
        p.setFloorExempt(true); // first-order offer: acquisition spend, budget-capped
        p.setActive(true);
        return promoRepo.save(p);
    }

    /** Only advertise a code on an outlet's card if the profit floor lets it
     *  give something on a minimum-size order from that outlet. */
    private boolean fitsFloor(String outletId, Map<String, Object> offer) {
        double min = Math.max(offer.get("minOrderValue") instanceof Number n ? n.doubleValue() : 0, 199);
        return eligibility.allowance(PromoEligibility.Cart.of(min, Map.of(outletId, min), 0)) > 0;
    }

    /** The personal code for one AI decision — made once, then reused all day. */
    synchronized PromoCode codeFor(String phone, Map<?, ?> m) {
        String ruleKey = "ENGINE:" + m.get("assignmentId");
        PromoCode existing = promoRepo.findFirstByRuleKey(ruleKey).orElse(null);
        if (existing != null) return existing;
        String outletId = String.valueOf(m.get("outletId"));
        boolean fd = "FREE_DELIVERY".equals(m.get("kind"));
        int percent = num(m.get("percent")), cap = num(m.get("cap")), min = num(m.get("minOrder"));
        PromoCode p = new PromoCode();
        String code;
        do {
            code = codeName(outletId, fd, percent, cap, min, RANDOM);
        } while (promoRepo.existsByCodeIgnoreCase(code));
        p.setCode(code);
        p.setDiscountPercent(fd ? 0 : percent);
        p.setCapRupees(fd ? 0 : cap);
        p.setMinOrderValue(min);
        p.setFreeDelivery(fd);
        p.setFirstOrderOnly(false);
        p.setActive(true);
        p.setPhone(phone);
        p.setMaxUses(1);
        p.setOutletId(outletId);
        p.setFloorExempt(Boolean.TRUE.equals(m.get("launch")));
        p.setExpiresAt(LocalDateTime.of(LocalDate.now(FunnelService.IST), LocalTime.of(23, 59)));
        p.setSource(PromobotService.SOURCE);
        p.setRuleKey(ruleKey);
        return promoRepo.save(p);
    }

    /** GET59OFF199-K7Q (₹59 off above ₹199), GET20UPTO80-K7Q (20% up to ₹80), GETFREEDEL-K7Q; suffix keeps it unique. */
    static String codeName(String outletId, boolean freeDelivery, int percent, int cap, int min, Random random) {
        StringBuilder b = new StringBuilder("GET");
        // A flat offer (₹cap off, stored as 100% up to ₹cap) reads GET59OFF199.
        b.append(freeDelivery ? "FREEDEL" : percent >= 100 ? cap + "OFF" + (min > 0 ? String.valueOf(min) : "")
                : percent + (cap > 0 ? "UPTO" + cap : "OFF")).append('-');
        for (int i = 0; i < 3; i++) b.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        return b.toString();
    }

    private Map<String, Object> row(PromoCode p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", p.getCode());
        m.put("headline", PromoEligibility.headline(p));
        m.put("discountPercent", p.getDiscountPercent());
        m.put("capRupees", p.getCapRupees());
        m.put("minOrderValue", p.getMinOrderValue());
        m.put("freeDelivery", Boolean.TRUE.equals(p.getFreeDelivery()));
        m.put("firstOrderOnly", false);
        m.put("personal", true);
        m.put("expiresAt", p.getExpiresAt() == null ? null : p.getExpiresAt().toString());
        m.put("outletId", p.getOutletId());
        return m;
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
