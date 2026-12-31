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
    private final ProfitFloor floor;

    /**
     * What a code is checked against: the food total, ₹ per outlet, the
     * delivery charge before any waiver, and — when known (checkout, newer
     * apps' cart preview) — the cart lines and the road distance, which make
     * the profit floor exact. [stage]: who is ordering (first order, early
     * orders, regular) — each has its own floor; unknown = REGULAR.
     */
    public record Cart(double total, Map<String, Double> outletTotals, double deliveryCharge,
                       List<ProfitFloor.Line> lines, Double distanceKm, ProfitFloor.Stage stage) {
        public Cart(double total, Map<String, Double> outletTotals, double deliveryCharge,
                    List<ProfitFloor.Line> lines, Double distanceKm) {
            this(total, outletTotals, deliveryCharge, lines, distanceKm, ProfitFloor.Stage.REGULAR);
        }

        public static Cart of(double total, Map<String, Double> outletTotals, double deliveryCharge) {
            return new Cart(total, outletTotals, deliveryCharge, null, null);
        }

        public ProfitFloor.Stage stage() {
            return stage == null ? ProfitFloor.Stage.REGULAR : stage;
        }
    }

    /** ₹ the code saves on this cart after the profit floor (0 = can't be used here). */
    public double flooredSavings(PromoCode p, Cart c) {
        double raw = savings(p, c.total(), c.deliveryCharge(), c.outletTotals());
        return Math.max(0, Math.min(raw, Math.floor(allowance(c))));
    }

    /**
     * ₹ of discount (incl. waived delivery) this cart can carry and still
     * make the minimum profit (see ProfitFloor). Every code is held to it —
     * welcome, launch and staff codes too.
     */
    public double allowance(Cart c) {
        if (c.lines() != null && !c.lines().isEmpty()) {
            return floor.allowance(c.lines(), c.distanceKm(), c.deliveryCharge(), c.stage());
        }
        return floor.estimate(c.total(), c.outletTotals(), c.deliveryCharge(), c.stage());
    }

    public double allowance(PromoCode p, Cart c) {
        return allowance(c);
    }

    /** Why the floor refuses [p] here: how much more to add, or that these items can't carry it. */
    public String floorMessage(PromoCode p, Cart c) {
        double need = savings(p, c.total(), c.deliveryCharge(), c.outletTotals()) - allowance(c);
        Map<String, Double> ratio = floor.marginRatio();
        String outlet = p.getOutletId() != null ? p.getOutletId() : OutletBrandService.DEFAULT_OUTLET;
        double r = ratio.getOrDefault(outlet, 0.0);
        if (need > 0 && r > 0.05) {
            double more = Math.ceil(need / r / 10.0) * 10; // round up to ₹10
            if (more <= 1000) return "Add ₹" + String.format("%.0f", more) + " more to use " + p.getCode();
        }
        return p.getCode() + FLOOR_MESSAGE;
    }

    public static final String FLOOR_MESSAGE = " can't be used on this order — these items are already at our lowest price";

    /**
     * The part of the cart a code counts: the whole cart, or for an
     * outlet-only code just that outlet's items ([outletTotals] = outlet id →
     * ₹; an old app that doesn't send it can't use outlet-only codes).
     */
    public static double scoped(PromoCode p, double total, Map<String, Double> outletTotals) {
        if (p.getOutletId() == null) return total;
        if (outletTotals == null) return 0.0;
        return outletTotals.getOrDefault(p.getOutletId(), 0.0);
    }

    /** As {@link #reject(PromoCode, String, double)}, for a cart split by outlet. */
    public String reject(PromoCode p, String phone, double total, Map<String, Double> outletTotals) {
        if (p == null || p.getOutletId() == null) return reject(p, phone, total);
        double part = scoped(p, total, outletTotals);
        String why = reject(p, phone, part);
        if (why != null && part < p.getMinOrderValue() && why.startsWith("Add ₹")) {
            return "Add ₹" + String.format("%.0f", Math.ceil(p.getMinOrderValue() - part)) + " more from "
                    + outletName(p.getOutletId()) + " to use " + p.getCode();
        }
        return why;
    }

    public static double savings(PromoCode p, double total, double deliveryCharge, Map<String, Double> outletTotals) {
        return savings(p, scoped(p, total, outletTotals), deliveryCharge);
    }

    private String outletName(String id) {
        try {
            String n = jdbc.queryForObject("SELECT name FROM outlets WHERE id = ?", String.class, id);
            return n == null ? "that restaurant" : n;
        } catch (Exception e) {
            return "that restaurant";
        }
    }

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
        if (p.getActiveHours() != null && !inHours(p.getActiveHours(), LocalDateTime.now(FunnelService.IST).toLocalTime())) {
            return p.getCode() + " works " + hoursLabel(p.getActiveHours());
        }
        if (p.getMaxPriorOrders() != null && phone != null && floor.onlineOrders(phone) > p.getMaxPriorOrders()) {
            return p.getCode() + " is only for your first " + (p.getMaxPriorOrders() + 1) + " app orders";
        }
        if (Boolean.TRUE.equals(p.getFirstOrderOnly())) {
            // First *app* order: eating in before doesn't count — those are the
            // customers we most want ordering from the app.
            boolean first = floor.stage(phone) == ProfitFloor.Stage.FIRST;
            if (!first) return p.getCode() + " is only valid on your first app order";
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
    public PromoCode best(String phone, Cart c) {
        return candidates(phone).stream()
                .filter(p -> reject(p, phone, c.total(), c.outletTotals()) == null)
                .filter(p -> flooredSavings(p, c) > 0)
                .max(Comparator.comparingDouble((PromoCode p) -> flooredSavings(p, c))
                        .thenComparing(p -> p.getPhone() != null)) // a tie goes to the personal offer
                .orElse(null);
    }

    /** "20% OFF up to ₹60" / "₹50 OFF" / "FREE DELIVERY". */
    public static String headline(PromoCode p) {
        String h;
        if (Boolean.TRUE.equals(p.getFreeDelivery())) {
            h = p.getCapRupees() > 0 ? "FREE DELIVERY up to ₹" + p.getCapRupees() : "FREE DELIVERY";
        } else if (p.getDiscountPercent() != null && p.getDiscountPercent() >= 100) {
            // Flat offer: 100% up to ₹cap with a minimum above cap = "₹cap OFF".
            h = "₹" + p.getCapRupees() + " OFF";
        } else {
            h = p.getDiscountPercent() + "% OFF up to ₹" + p.getCapRupees();
        }
        // Apps show the headline as is, so who/when goes in it (no app update needed).
        if (p.getMaxPriorOrders() != null) h += " · first " + (p.getMaxPriorOrders() + 1) + " orders";
        if (p.getActiveHours() != null) h += " · " + mealLabel(p.getActiveHours());
        return h;
    }

    /** "12:00-15:00,19:30-22:30" contains [t]? Malformed parts are ignored. */
    static boolean inHours(String spec, java.time.LocalTime t) {
        for (String part : spec.split(",")) {
            String[] ab = part.trim().split("-");
            if (ab.length != 2) continue;
            try {
                java.time.LocalTime a = java.time.LocalTime.parse(ab[0].trim()), b = java.time.LocalTime.parse(ab[1].trim());
                if (a.isBefore(b) ? !t.isBefore(a) && t.isBefore(b) : !t.isBefore(a) || t.isBefore(b)) return true;
            } catch (Exception ignored) {
                // skip
            }
        }
        return false;
    }

    /** "12:00-15:00,19:30-22:30" → "12 PM–3 PM, 7:30 PM–10:30 PM". */
    static String hoursLabel(String spec) {
        List<String> out = new ArrayList<>();
        for (String part : spec.split(",")) {
            String[] ab = part.trim().split("-");
            if (ab.length != 2) continue;
            try {
                out.add(clock(java.time.LocalTime.parse(ab[0].trim())) + "–" + clock(java.time.LocalTime.parse(ab[1].trim())));
            } catch (Exception ignored) {
                // skip
            }
        }
        return out.isEmpty() ? "at set times" : "from " + String.join(" and ", out);
    }

    /** Short tag for offer cards: "lunch & dinner", "lunch", "dinner" or the hours. */
    static String mealLabel(String spec) {
        boolean lunch = false, dinner = false, other = false;
        for (String part : spec.split(",")) {
            String[] ab = part.trim().split("-");
            try {
                int h = java.time.LocalTime.parse(ab[0].trim()).getHour();
                if (h >= 11 && h < 16) lunch = true; else if (h >= 18 && h < 23) dinner = true; else other = true;
            } catch (Exception e) {
                other = true;
            }
        }
        if (!other && lunch && dinner) return "lunch & dinner";
        if (!other && lunch) return "lunch time";
        if (!other && dinner) return "dinner time";
        return hoursLabel(spec).replaceFirst("^from ", "");
    }

    private static String clock(java.time.LocalTime t) {
        int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return h + (t.getMinute() == 0 ? "" : ":" + String.format("%02d", t.getMinute())) + (t.getHour() < 12 ? " AM" : " PM");
    }

    /** "₹59 off above ₹199" / "20% off up to ₹80 above ₹399" — for notifications. */
    public static String describe(PromoCode p) {
        String above = p.getMinOrderValue() > 0 ? " above ₹" + p.getMinOrderValue() : "";
        if (Boolean.TRUE.equals(p.getFreeDelivery())) return "free delivery" + above;
        if (p.getDiscountPercent() != null && p.getDiscountPercent() >= 100) return "₹" + p.getCapRupees() + " off" + above;
        return p.getDiscountPercent() + "% off up to ₹" + p.getCapRupees() + above;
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
            if (phone == null && (Boolean.TRUE.equals(p.getFirstOrderOnly()) || p.getMaxPriorOrders() != null)) {
                if (p.getExpiresAt() != null && LocalDateTime.now(FunnelService.IST).isAfter(p.getExpiresAt())) continue;
                if (p.getActiveHours() != null && !inHours(p.getActiveHours(), LocalDateTime.now(FunnelService.IST).toLocalTime())) continue;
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
            m.put("newCustomer", p.getMaxPriorOrders() != null);
            m.put("timed", p.getActiveHours() != null);
            m.put("personal", p.getPhone() != null);
            m.put("outletId", p.getOutletId());
            m.put("expiresAt", p.getExpiresAt() == null ? null : p.getExpiresAt().toString());
            out.add(m);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> !(Boolean) m.get("personal"))
                .thenComparing(m -> -maxSaving(m)));
        return capPerOutlet(out, MAX_OFFERS_PER_OUTLET);
    }

    /** Most offers one outlet shows; codes for every outlet (outletId null) count towards each. */
    public static final int MAX_OFFERS_PER_OUTLET = 5;

    /**
     * Keeps at most [max] offers per outlet, choosing in this order: personal
     * offers, ONE welcome (first-order) offer — the biggest, free delivery, then
     * the shop-offer steps spread from easiest to biggest. Order of the list is kept.
     */
    static List<Map<String, Object>> capPerOutlet(List<Map<String, Object>> offers, int max) {
        java.util.function.ToIntFunction<Map<String, Object>> rank = m ->
                Boolean.TRUE.equals(m.get("personal")) ? 0
                        : Boolean.TRUE.equals(m.get("firstOrderOnly")) || Boolean.TRUE.equals(m.get("newCustomer")) ? 1
                        : Boolean.TRUE.equals(m.get("timed")) ? 2
                        : Boolean.TRUE.equals(m.get("freeDelivery")) ? 3 : 4;
        // Globals first (they show at every outlet): one welcome offer at most.
        List<Map<String, Object>> globals = new ArrayList<>();
        boolean welcome = false;
        for (Map<String, Object> m : offers.stream().filter(m -> m.get("outletId") == null)
                .sorted(Comparator.comparingInt(rank)).toList()) {
            if (Boolean.TRUE.equals(m.get("firstOrderOnly"))) {
                if (welcome) continue;
                welcome = true;
            }
            if (globals.size() < Math.min(3, max)) globals.add(m);
        }
        java.util.Set<Map<String, Object>> keep = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        keep.addAll(globals);
        java.util.Set<Object> outlets = new java.util.LinkedHashSet<>();
        offers.forEach(m -> { if (m.get("outletId") != null) outlets.add(m.get("outletId")); });
        for (Object outlet : outlets) {
            int room = max - globals.size();
            boolean outletWelcome = welcome;
            List<Map<String, Object>> mine = offers.stream().filter(m -> outlet.equals(m.get("outletId"))).toList();
            List<Map<String, Object>> special = new ArrayList<>(), steps = new ArrayList<>();
            for (Map<String, Object> m : mine.stream().sorted(Comparator.comparingInt(rank)).toList()) {
                if (rank.applyAsInt(m) < 4) {
                    if (Boolean.TRUE.equals(m.get("firstOrderOnly"))) {
                        if (outletWelcome) continue;
                        outletWelcome = true;
                    }
                    special.add(m);
                } else {
                    steps.add(m);
                }
            }
            for (Map<String, Object> m : special) {
                if (room <= 0) break;
                keep.add(m);
                room--;
            }
            // Steps easiest → biggest; if they don't all fit, keep an even spread incl. both ends.
            steps.sort(Comparator.comparingInt(m -> m.get("minOrderValue") instanceof Number n ? n.intValue() : 0));
            if (room > 0 && !steps.isEmpty()) {
                if (steps.size() <= room) {
                    keep.addAll(steps);
                } else if (room == 1) {
                    keep.add(steps.get(0));
                } else {
                    for (int i = 0; i < room; i++) keep.add(steps.get(Math.round(i * (steps.size() - 1) / (float) (room - 1))));
                }
            }
        }
        return offers.stream().filter(keep::contains).toList();
    }

    private static int maxSaving(Map<String, Object> m) {
        int cap = (Integer) m.get("capRupees");
        return Boolean.TRUE.equals(m.get("freeDelivery")) ? (cap > 0 ? cap : 30) : cap;
    }
}
