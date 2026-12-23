package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PromoCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One place that decides whether a promo code applies to a customer's cart
 * and what it saves — used by the cart preview, auto-apply ("best code"),
 * the offer banners and, at checkout, OrderService. Covers public codes and
 * Promobot's personal ones (one phone, one use, an expiry).
 */
@Service
@RequiredArgsConstructor
public class PromoEligibility {

    private final PromoCodeRepository promoRepo;
    private final OrderRepository orderRepo;
    private final JdbcTemplate jdbc;

    /** Why [p] can't be used by [phone] on a cart of [subtotal] — or null when it can. */
    public String reject(PromoCode p, String phone, double subtotal) {
        if (p == null || !Boolean.TRUE.equals(p.getActive())) return "Invalid or expired promo code";
        if (p.getExpiresAt() != null && LocalDateTime.now(FunnelService.IST).isAfter(p.getExpiresAt())) {
            return p.getCode() + " has expired";
        }
        if (p.getPhone() != null && !p.getPhone().equals(phone)) return "Invalid or expired promo code";
        if (p.getMaxUses() != null && uses(p.getCode()) >= p.getMaxUses()) return p.getCode() + " has already been used";
        if (subtotal < p.getMinOrderValue()) {
            return "Add ₹" + String.format("%.0f", Math.ceil(p.getMinOrderValue() - subtotal)) + " more to use "
                    + p.getCode() + " (minimum ₹" + p.getMinOrderValue() + ")";
        }
        if (Boolean.TRUE.equals(p.getFirstOrderOnly())) {
            boolean first = phone != null && !"WALK-IN".equals(phone)
                    && orderRepo.findByMobileNumberOrderByOrderDateDesc(phone).isEmpty();
            if (!first) return p.getCode() + " is only valid on your first order";
        }
        return null;
    }

    /** ₹ the code saves: food discount, or the delivery charge it waives. */
    public static double savings(PromoCode p, double subtotal, double deliveryCharge) {
        if (Boolean.TRUE.equals(p.getFreeDelivery())) {
            return p.getCapRupees() > 0 ? Math.min(deliveryCharge, p.getCapRupees()) : deliveryCharge;
        }
        return Math.min(subtotal * p.getDiscountPercent() / 100.0, p.getCapRupees());
    }

    /** Non-cancelled orders that used [code]. */
    public int uses(String code) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE promo_code = ? AND order_status <> 'CANCELLED'", Integer.class, code);
        return n == null ? 0 : n;
    }

    /** Codes this customer could ever use: public ones plus their own personal ones. */
    public List<PromoCode> candidates(String phone) {
        List<PromoCode> out = new ArrayList<>();
        for (PromoCode p : promoRepo.findAllByActiveTrueOrderByCreatedAtDesc()) {
            if (p.getPhone() == null || p.getPhone().equals(phone)) out.add(p);
        }
        return out;
    }

    /** The code that saves this customer the most on this cart, or null. */
    public PromoCode best(String phone, double subtotal, double deliveryCharge) {
        return candidates(phone).stream()
                .filter(p -> reject(p, phone, subtotal) == null)
                .filter(p -> savings(p, subtotal, deliveryCharge) > 0)
                .max(Comparator.comparingDouble((PromoCode p) -> savings(p, subtotal, deliveryCharge))
                        .thenComparing(p -> p.getPhone() != null)) // a tie goes to the personal offer
                .orElse(null);
    }

    /** "20% OFF up to ₹60" / "FREE DELIVERY". */
    public static String headline(PromoCode p) {
        if (Boolean.TRUE.equals(p.getFreeDelivery())) {
            return p.getCapRupees() > 0 ? "FREE DELIVERY up to ₹" + p.getCapRupees() : "FREE DELIVERY";
        }
        return p.getDiscountPercent() + "% OFF up to ₹" + p.getCapRupees();
    }

    /**
     * Offers to show this customer (banners, offer list): their personal
     * codes first, then public ones, biggest possible saving first. Leaves out
     * expired, used-up and first-order codes they can't use.
     */
    public List<Map<String, Object>> offersFor(String phone) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PromoCode p : candidates(phone)) {
            // Ignore the minimum order here; a guest (no phone yet) still sees
            // first-order codes — they'll be new when they log in.
            if (phone == null && Boolean.TRUE.equals(p.getFirstOrderOnly())) {
                if (p.getExpiresAt() != null && LocalDateTime.now(FunnelService.IST).isAfter(p.getExpiresAt())) continue;
            } else if (reject(p, phone, Double.MAX_VALUE / 4) != null) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.getCode());
            m.put("headline", headline(p));
            m.put("discountPercent", p.getDiscountPercent());
            m.put("capRupees", p.getCapRupees());
            m.put("minOrderValue", p.getMinOrderValue());
            m.put("freeDelivery", Boolean.TRUE.equals(p.getFreeDelivery()));
            m.put("firstOrderOnly", Boolean.TRUE.equals(p.getFirstOrderOnly()));
            m.put("personal", p.getPhone() != null);
            m.put("expiresAt", p.getExpiresAt() == null ? null : p.getExpiresAt().toString());
            out.add(m);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> !(Boolean) m.get("personal"))
                .thenComparing(m -> -maxSaving(m)));
        return out;
    }

    private static int maxSaving(Map<String, Object> m) {
        int cap = (Integer) m.get("capRupees");
        return Boolean.TRUE.equals(m.get("freeDelivery")) ? (cap > 0 ? cap : 30) : cap;
    }
}
