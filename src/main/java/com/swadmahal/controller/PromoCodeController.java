package com.swadmahal.controller;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PromoCodeRepository;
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

    /** GET /v1/promo-codes — all codes, active and inactive, newest first. */
    @GetMapping
    public ResponseEntity<List<PromoCode>> list() {
        return ResponseEntity.ok(promoCodeRepo.findAllByOrderByCreatedAtDesc());
    }

    /**
     * GET /v1/promo-codes/active — active codes only, for the customer app's
     * "View offers" list so customers don't have to remember codes by heart.
     */
    @GetMapping("/active")
    public ResponseEntity<List<PromoCode>> listActive() {
        return ResponseEntity.ok(promoCodeRepo.findAllByActiveTrueOrderByCreatedAtDesc());
    }

    /**
     * POST /v1/promo-codes
     * Body: { "code": "FIRST50", "discountPercent": 50, "capRupees": 50,
     *          "minOrderValue": 250, "firstOrderOnly": true }
     * Free delivery: { "code": "FREEDEL", "freeDelivery": true, "minOrderValue": 300,
     *          "capRupees": 0 (0 = waive the whole delivery charge) }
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
        if (!freeDelivery && (percent == null || cap == null)) {
            return ResponseEntity.badRequest().body(Map.of("error", "discountPercent and capRupees are required"));
        }
        PromoCode p = new PromoCode();
        p.setCode(code);
        p.setFreeDelivery(freeDelivery);
        p.setDiscountPercent(percent != null ? percent : 0);
        p.setCapRupees(cap != null ? cap : 0);
        p.setMinOrderValue(body.get("minOrderValue") != null ? ((Number) body.get("minOrderValue")).intValue() : 0);
        p.setFirstOrderOnly(Boolean.TRUE.equals(body.get("firstOrderOnly")));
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
    public ResponseEntity<Map<String, Object>> validate(@RequestBody Map<String, Object> body) {
        String code = body.get("code") != null ? body.get("code").toString().trim() : null;
        String mobileNumber = body.get("mobileNumber") != null ? body.get("mobileNumber").toString() : null;
        double cartTotal = body.get("cartTotal") != null ? ((Number) body.get("cartTotal")).doubleValue() : 0.0;

        if (code == null || code.isEmpty()) {
            return ResponseEntity.ok(Map.of("valid", false, "message", "Enter a promo code"));
        }
        PromoCode promo = promoCodeRepo.findByCodeIgnoreCaseAndActiveTrue(code).orElse(null);
        if (promo == null) {
            return ResponseEntity.ok(Map.of("valid", false, "message", "Invalid or expired promo code"));
        }
        if (cartTotal < promo.getMinOrderValue()) {
            return ResponseEntity.ok(Map.of(
                    "valid", false,
                    "message", "Add ₹" + String.format("%.0f", promo.getMinOrderValue() - cartTotal)
                            + " more to use " + promo.getCode() + " (minimum ₹" + promo.getMinOrderValue() + ")"));
        }
        if (promo.getFirstOrderOnly()) {
            boolean isFirstOrder = mobileNumber != null && !mobileNumber.equals("WALK-IN")
                    && orderRepository.findByMobileNumberOrderByOrderDateDesc(mobileNumber).isEmpty();
            if (!isFirstOrder) {
                return ResponseEntity.ok(Map.of("valid", false, "message", promo.getCode() + " is only valid on your first order"));
            }
        }
        if (Boolean.TRUE.equals(promo.getFreeDelivery())) {
            // Delivery charge isn't known here (it depends on the address), so
            // the app zeroes its own quote; the server waives it at checkout.
            return ResponseEntity.ok(Map.of(
                    "valid", true,
                    "code", promo.getCode(),
                    "discountAmount", 0.0,
                    "freeDelivery", true,
                    "deliveryWaiverCap", promo.getCapRupees(),
                    "message", promo.getCode() + " applied! Free delivery"
                            + (promo.getCapRupees() > 0 ? " (up to ₹" + promo.getCapRupees() + ")" : "")));
        }
        double uncapped = cartTotal * promo.getDiscountPercent() / 100.0;
        double discount = Math.min(uncapped, promo.getCapRupees());
        return ResponseEntity.ok(Map.of(
                "valid", true,
                "code", promo.getCode(),
                "discountAmount", discount,
                "freeDelivery", false,
                "message", promo.getCode() + " applied! You saved ₹" + String.format("%.0f", discount)));
    }
}
