package com.swadmahal.controller;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PromoCodeRepository;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.PromoEligibility;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Promo code management (partner app's Settings tab). Codes are never
 * deleted outright, just toggled inactive — redemption history (via
 * OrderService) stays meaningful even after a code is retired.
 */
@RestController
@RequestMapping("/promo-codes")
@RequiredArgsConstructor
@Slf4j
public class PromoCodeController {

    private final PromoCodeRepository promoCodeRepo;
    private final OrderRepository orderRepository;
    private final PromoEligibility eligibility;
    private final CustomerJwtService customerJwtService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.swadmahal.service.MenuService menuService;
    private final com.swadmahal.service.ProfitFloor profitFloor;

    private String phone(String authorization) {
        return authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
    }

    /**
     * GET /v1/promo-codes — staff codes, active and inactive, newest first.
     * Promobot's personal codes are left out (see /v1/promobot).
     */
    @GetMapping
    public ResponseEntity<List<PromoCode>> list() {
        return ResponseEntity.ok(promoCodeRepo.findAllByOrderByCreatedAtDesc().stream()
                .filter(p -> p.getSource() == null).toList());
    }

    /**
     * GET /v1/promo-codes/for-me — offers this customer can use (their
     * personal Promobot codes first, then public ones, biggest first) for the
     * banners on the outlet cards. Personal ones need the customer's login.
     */
    @GetMapping("/for-me")
    public ResponseEntity<List<Map<String, Object>>> forMe(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(eligibility.offersFor(phone(authorization)));
    }

    /**
     * POST /v1/promo-codes/best {cartTotal, deliveryCharge} — the code that saves
     * this customer the most right now, for auto-apply in the cart. Same reply
     * as /validate (plus "personal" and "expiresAt"), or {valid:false}.
     */
    @PostMapping("/best")
    public ResponseEntity<Map<String, Object>> best(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = phone(authorization);
        if (phone == null && body.get("mobileNumber") != null) phone = body.get("mobileNumber").toString();
        double cartTotal = body.get("cartTotal") instanceof Number n ? n.doubleValue() : 0.0;
        PromoEligibility.Cart cart = cart(body, cartTotal, phone);
        String authed = phone(authorization);
        final String who = phone;
        PromoCode best = eligibility.candidates(phone).stream()
                .filter(p -> p.getPhone() == null || p.getPhone().equals(authed)) // personal: own login only
                .filter(p -> eligibility.reject(p, who, cartTotal, cart.outletTotals()) == null)
                .filter(p -> eligibility.flooredSavings(p, cart) > 0)
                .max(java.util.Comparator.comparingDouble((PromoCode p) -> eligibility.flooredSavings(p, cart))
                        .thenComparing(p -> p.getPhone() != null))
                .orElse(null);
        if (best == null) return ResponseEntity.ok(Map.of("valid", false));
        Map<String, Object> out = new java.util.LinkedHashMap<>(applied(best, PromoEligibility.scoped(best, cartTotal, cart.outletTotals()),
                eligibility.allowance(best, cart), ""));
        out.put("personal", best.getPhone() != null);
        out.put("expiresAt", best.getExpiresAt() == null ? null : best.getExpiresAt().toString());
        out.put("headline", PromoEligibility.headline(best));
        out.put("outletId", best.getOutletId());
        return ResponseEntity.ok(out);
    }

    /**
     * The cart a preview is checked against. Newer apps also send
     * "items": [{productId, quantity}] and "distanceKm" so the profit floor
     * matches checkout exactly; prices always come from the menu, never the app.
     */
    PromoEligibility.Cart cart(Map<String, Object> body, double cartTotal, String phone) {
        double delivery = body.get("deliveryCharge") instanceof Number n ? n.doubleValue() : 0.0;
        Double km = body.get("distanceKm") instanceof Number n && n.doubleValue() >= 0 ? n.doubleValue() : null;
        List<com.swadmahal.service.ProfitFloor.Line> lines = null;
        if (body.get("items") instanceof List<?> list && !list.isEmpty()) {
            lines = new java.util.ArrayList<>();
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || m.get("productId") == null || !(m.get("quantity") instanceof Number q)) continue;
                String id = m.get("productId").toString();
                Integer price = menuService.effectivePrice(id, true);
                if (price != null && q.intValue() > 0) lines.add(new com.swadmahal.service.ProfitFloor.Line(id, q.intValue(), price));
            }
            if (lines.isEmpty()) lines = null;
        }
        return new PromoEligibility.Cart(cartTotal, outletTotals(body), delivery, lines, km, profitFloor.stage(phone));
    }

    /** {"outletTotals": {"oye-tandoors": 240, ...}} → map, or null when the app doesn't send it. */
    @SuppressWarnings("unchecked")
    static Map<String, Double> outletTotals(Map<String, Object> body) {
        if (!(body.get("outletTotals") instanceof Map<?, ?> m)) return null;
        Map<String, Double> out = new java.util.HashMap<>();
        ((Map<Object, Object>) m).forEach((k, v) -> {
            if (k != null && v instanceof Number n) out.put(k.toString(), n.doubleValue());
        });
        return out;
    }

    /** The /validate reply for a code that applies. */
    /** [allowance] = ₹ the profit floor lets this cart give (see ProfitFloor). */
    static Map<String, Object> applied(PromoCode promo, double cartTotal, double allowance, String floorMessage) {
        String refused = floorMessage == null || floorMessage.isBlank() ? promo.getCode() + PromoEligibility.FLOOR_MESSAGE : floorMessage;
        if (Boolean.TRUE.equals(promo.getFreeDelivery())) {
            if (allowance <= 0) return Map.of("valid", false, "message", refused);
            int cap = promo.getCapRupees();
            if (Double.isFinite(allowance) && (cap <= 0 || allowance < cap)) cap = Math.max(1, (int) Math.floor(allowance));
            return Map.of(
                    "valid", true,
                    "code", promo.getCode(),
                    "discountAmount", 0.0,
                    "freeDelivery", true,
                    "deliveryWaiverCap", cap,
                    "message", promo.getCode() + " applied! Free delivery"
                            + (cap > 0 ? " (up to ₹" + cap + ")" : ""));
        }
        double discount = Math.min(PromoEligibility.savings(promo, cartTotal, 0), Math.max(0, Math.floor(allowance)));
        if (discount <= 0) return Map.of("valid", false, "message", refused);
        return Map.of(
                "valid", true,
                "code", promo.getCode(),
                "discountAmount", discount,
                "freeDelivery", false,
                "message", promo.getCode() + " applied! You saved ₹" + String.format("%.0f", discount));
    }

    /**
     * GET /v1/promo-codes/active — active codes only, for the customer app's
     * "View offers" list so customers don't have to remember codes by heart.
     */
    @GetMapping("/active")
    public ResponseEntity<List<PromoCode>> listActive() {
        java.time.LocalDateTime now = java.time.LocalDateTime.now(com.swadmahal.service.FunnelService.IST);
        java.util.Set<String> shown = eligibility.offersFor(null).stream()
                .map(o -> String.valueOf(o.get("code"))).collect(java.util.stream.Collectors.toSet());
        return ResponseEntity.ok(promoCodeRepo.findAllByActiveTrueOrderByCreatedAtDesc().stream()
                .filter(p -> p.getPhone() == null) // personal codes are private
                .filter(p -> p.getExpiresAt() == null || now.isBefore(p.getExpiresAt()))
                // Same offers as /for-me (max 5 per outlet, today's rotation), so the
                // outlet header and the cart never list different or extra codes.
                .filter(p -> shown.contains(p.getCode()))
                .toList());
    }

    /**
     * POST /v1/promo-codes
     * Body: { "code": "FIRST50", "discountPercent": 50, "capRupees": 50,
     *          "minOrderValue": 250, "firstOrderOnly": true }
     * Free delivery: { "code": "FREEDEL", "freeDelivery": true, "minOrderValue": 300,
     *          "capRupees": 0 (0 = waive the whole delivery charge) }
     * Flat ₹ off: { "code": "SAVE59OF199", "flatRupees": 59, "minOrderValue": 199 }
     * Optional: "outletId": "yum-veg" (only that outlet's items count; null = any outlet),
     *           "floorExempt": kept for old apps; every code is now held to the profit floor (ProfitFloor).
     */
    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body) {
        String code = body.get("code") != null ? body.get("code").toString().trim().toUpperCase() : null;
        if (code == null || code.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "code is required"));
        }
        if (promoCodeRepo.findByCodeIgnoreCaseAndActiveTrue(code).isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("error", "An active code with this name already exists"));
        }
        boolean freeDelivery = Boolean.TRUE.equals(body.get("freeDelivery"));
        Integer percent = intOrNull(body.get("discountPercent"));
        Integer cap = intOrNull(body.get("capRupees"));
        int minOrder = body.get("minOrderValue") instanceof Number m ? m.intValue() : 0;
        Integer flat = intOrNull(body.get("flatRupees"));
        if (!freeDelivery && flat != null) {
            // Stored the way flat offers always are: 100% up to ₹flat.
            if (flat <= 0) return ResponseEntity.badRequest().body(Map.of("error", "Enter the ₹ amount off"));
            if (minOrder <= flat) {
                return ResponseEntity.badRequest().body(Map.of("error",
                        "Minimum order must be more than the ₹" + flat + " off"));
            }
            percent = 100;
            cap = flat;
        }
        String outletId = body.get("outletId") instanceof String o && !o.isBlank() ? o.trim() : null;
        if (outletId != null) {
            Integer known = jdbc.queryForObject("SELECT COUNT(*) FROM outlets WHERE id = ?", Integer.class, outletId);
            if (known == null || known == 0) return ResponseEntity.badRequest().body(Map.of("error", "Unknown outlet " + outletId));
        }
        if (!freeDelivery && (percent == null || cap == null)) {
            return ResponseEntity.badRequest().body(Map.of("error", "discountPercent and capRupees are required"));
        }
        PromoCode p = new PromoCode();
        p.setCode(code);
        p.setFreeDelivery(freeDelivery);
        p.setDiscountPercent(percent != null ? percent : 0);
        p.setCapRupees(cap != null ? cap : 0);
        p.setMinOrderValue(minOrder);
        p.setFirstOrderOnly(Boolean.TRUE.equals(body.get("firstOrderOnly")));
        p.setOutletId(outletId);
        p.setFloorExempt(Boolean.TRUE.equals(body.get("floorExempt")));
        p.setMaxPriorOrders(intOrNull(body.get("maxPriorOrders")));
        String hours = body.get("activeHours") instanceof String h && !h.isBlank() ? h.trim() : null;
        if (hours != null && !hours.matches("\\d{1,2}:\\d{2}-\\d{1,2}:\\d{2}(,\\s*\\d{1,2}:\\d{2}-\\d{1,2}:\\d{2})*")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Hours look like 12:00-15:00,19:30-22:30"));
        }
        p.setActiveHours(hours);
        p.setActive(true);
        PromoCode saved = promoCodeRepo.save(p);
        log.info("[PromoCode] Created: {} ({}% off, cap ₹{}, min ₹{}, freeDelivery={})",
                saved.getCode(), saved.getDiscountPercent(), saved.getCapRupees(), saved.getMinOrderValue(),
                saved.getFreeDelivery());
        return ResponseEntity.ok(saved);
    }

    private static Integer intOrNull(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    /**
     * PATCH /v1/promo-codes/{id}
     * Body: any of discountPercent, capRupees, minOrderValue, firstOrderOnly, active.
     * "active": false is how staff stop a promo code without deleting it.
     */
    @PatchMapping("/{id}")
    public ResponseEntity<PromoCode> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        PromoCode p = promoCodeRepo.findById(id).orElseThrow();
        if (body.containsKey("discountPercent")) p.setDiscountPercent(((Number) body.get("discountPercent")).intValue());
        if (body.containsKey("capRupees")) p.setCapRupees(((Number) body.get("capRupees")).intValue());
        if (body.containsKey("minOrderValue")) p.setMinOrderValue(((Number) body.get("minOrderValue")).intValue());
        if (body.containsKey("firstOrderOnly")) p.setFirstOrderOnly((Boolean) body.get("firstOrderOnly"));
        if (body.containsKey("active")) p.setActive((Boolean) body.get("active"));
        if (body.containsKey("floorExempt")) p.setFloorExempt(Boolean.TRUE.equals(body.get("floorExempt")));
        if (body.containsKey("maxPriorOrders")) p.setMaxPriorOrders(intOrNull(body.get("maxPriorOrders")));
        if (body.containsKey("activeHours")) {
            String h = body.get("activeHours") instanceof String s && !s.isBlank() ? s.trim() : null;
            p.setActiveHours(h);
        }
        PromoCode saved = promoCodeRepo.save(p);
        log.info("[PromoCode] Updated: {} (active={})", saved.getCode(), saved.getActive());
        return ResponseEntity.ok(saved);
    }

    /**
     * DELETE /v1/promo-codes/{id} — remove an old code for good (staff tidy-up).
     * Past orders keep the code's name, so their history is unaffected.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(@PathVariable Long id) {
        return promoCodeRepo.findById(id).map(p -> {
            promoCodeRepo.delete(p);
            log.info("[PromoCode] Deleted: {}", p.getCode());
            return ResponseEntity.ok(Map.of("deleted", p.getCode()));
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Preview-only check used by the cart screen — does NOT place an order
     * or record a redemption, just tells the customer whether the code
     * would apply and for how much, so they get an explanatory prompt
     * before checkout instead of a surprise at order time. The real
     * discount is still recomputed and enforced server-side again in
     * OrderService.placeOrder() at actual checkout.
     * POST /v1/promo-codes/validate
     * Body: { "code": "FIRST50", "mobileNumber": "9876543210", "cartTotal": 199.0 }
     */
    @PostMapping("/validate")
    public ResponseEntity<Map<String, Object>> validate(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String code = body.get("code") != null ? body.get("code").toString().trim() : null;
        String mobileNumber = body.get("mobileNumber") != null ? body.get("mobileNumber").toString() : null;
        double cartTotal = body.get("cartTotal") != null ? ((Number) body.get("cartTotal")).doubleValue() : 0.0;

        if (code == null || code.isEmpty()) {
            return ResponseEntity.ok(Map.of("valid", false, "message", "Enter a promo code"));
        }
        PromoCode promo = promoCodeRepo.findByCodeIgnoreCaseAndActiveTrue(code).orElse(null);
        if (promo != null && promo.getPhone() != null && !promo.getPhone().equals(phone(authorization))) {
            promo = null; // someone else's personal code
        }
        String who = phone(authorization) != null ? phone(authorization) : mobileNumber;
        PromoEligibility.Cart cart = cart(body, cartTotal, who);
        String why = eligibility.reject(promo, mobileNumber, cartTotal, cart.outletTotals());
        if (why != null) return ResponseEntity.ok(Map.of("valid", false, "message", why));
        return ResponseEntity.ok(applied(promo, PromoEligibility.scoped(promo, cartTotal, cart.outletTotals()),
                eligibility.allowance(promo, cart), eligibility.floorMessage(promo, cart)));
    }
}
