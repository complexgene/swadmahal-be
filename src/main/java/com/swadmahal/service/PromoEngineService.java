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

    /** outletId → offer (same shape as /promo-codes/for-me rows, plus "ai"). */
    public Map<String, Map<String, Object>> outletOffers(String phone) {
        List<String> ids = outlets.active().stream().map(OutletBrandService.Outlet::id).toList();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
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
                    .findFirst()
                    .ifPresent(f -> out.put(id, f));
        }
        return out;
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
            code = codeName(outletId, fd, percent, cap, RANDOM);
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
        p.setExpiresAt(LocalDateTime.of(LocalDate.now(FunnelService.IST), LocalTime.of(23, 59)));
        p.setSource(PromobotService.SOURCE);
        p.setRuleKey(ruleKey);
        return promoRepo.save(p);
    }

    /** OYE20UPTO60-K7Q, YUM50OFF-K7Q, SWDFREEDEL-K7Q: outlet, then the deal; suffix keeps it unique. */
    static String codeName(String outletId, boolean freeDelivery, int percent, int cap, Random random) {
        String prefix = outletId.replaceAll("[^A-Za-z]", "").toUpperCase();
        prefix = "SWADMAHAL".equals(prefix) ? "SWD" : prefix.substring(0, Math.min(3, prefix.length()));
        StringBuilder b = new StringBuilder(prefix);
        // A flat offer (₹cap off, stored as 100% up to ₹cap) reads OYE50OFF.
        b.append(freeDelivery ? "FREEDEL" : percent >= 100 ? cap + "OFF" : percent + (cap > 0 ? "UPTO" + cap : "OFF")).append('-');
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
