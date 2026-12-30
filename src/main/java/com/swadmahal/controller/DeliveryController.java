package com.swadmahal.controller;

import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.DeliveryChargeService;
import com.swadmahal.service.PlaceNameService;
import com.swadmahal.service.RiderOtpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * GET /v1/delivery/quote?lat=..&lng=.. — distance from the outlet and the
 * delivery charge for that address, shown in the customer's cart. The same
 * calculation is re-run server-side when the order is placed. An address
 * outside the range also gets {@code nearest}: the closest place we deliver to.
 *
 * GET/PATCH /v1/delivery/settings — partner app: { enabled, freeKm, perKmRate }
 * GET/PATCH /v1/delivery/rider-settings — partner app: { baseFee, baseKm, perKmRate }
 */
@Slf4j
@RestController
@RequestMapping("/delivery")
@RequiredArgsConstructor
public class DeliveryController {

    private final DeliveryChargeService deliveryChargeService;
    private final CustomerJwtService customerJwtService;
    private final PlaceNameService placeNameService;
    private final com.swadmahal.service.ProfitFloor profitFloor;
    private final com.swadmahal.service.MenuService menuService;

    @GetMapping("/quote")
    public ResponseEntity<DeliveryChargeService.Quote> quote(
            @RequestParam double lat, @RequestParam double lng,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
        DeliveryChargeService.Quote quote =
                deliveryChargeService.quote(lat, lng, RiderOtpService.REVIEWER_PHONE.equals(phone));
        if (!quote.serviceable()) {
            quote = quote.withNearest(deliveryChargeService.nearestServiceable(lat, lng, placeNameService::placesNear));
        }
        return ResponseEntity.ok(quote);
    }

    @GetMapping("/settings")
    public ResponseEntity<DeliveryChargeService.Settings> settings() {
        return ResponseEntity.ok(deliveryChargeService.settings());
    }

    @PatchMapping("/settings")
    public ResponseEntity<?> updateSettings(@RequestBody Map<String, Object> body) {
        try {
            Object enabled = body.get("enabled");
            Object freeKm = body.get("freeKm");
            Object rate = body.get("perKmRate");
            DeliveryChargeService.Settings s = deliveryChargeService.updateSettings(
                    enabled == null ? null : Boolean.valueOf(enabled.toString()),
                    freeKm == null ? null : Double.parseDouble(freeKm.toString()),
                    rate == null ? null : (int) Double.parseDouble(rate.toString()));
            log.info("[Delivery] charge settings updated — {} , free {} km, ₹{}/km after",
                    s.enabled() ? "on" : "off", s.freeKm(), s.perKmRate());
            return ResponseEntity.ok(s);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/rider-settings")
    public ResponseEntity<DeliveryChargeService.RiderSettings> riderSettings() {
        return ResponseEntity.ok(deliveryChargeService.riderSettings());
    }

    /** Applies to orders placed after the change; already-placed orders keep their fee. */
    @PatchMapping("/rider-settings")
    public ResponseEntity<?> updateRiderSettings(@RequestBody Map<String, Object> body) {
        try {
            Object baseFee = body.get("baseFee");
            Object baseKm = body.get("baseKm");
            Object rate = body.get("perKmRate");
            DeliveryChargeService.RiderSettings r = deliveryChargeService.updateRiderSettings(
                    baseFee == null ? null : (int) Double.parseDouble(baseFee.toString()),
                    baseKm == null ? null : Double.parseDouble(baseKm.toString()),
                    rate == null ? null : (int) Double.parseDouble(rate.toString()));
            log.info("[Delivery] rider pay updated — ₹{} up to {} km, ₹{}/km after",
                    r.baseFee(), r.baseKm(), r.perKmRate());
            return ResponseEntity.ok(r);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * POST /v1/delivery/long-distance-fee {items:[{productId, quantity}], distanceKm, deliveryCharge}
     * → {fee, addToWaive}. A small basket from far away that wouldn't cover
     * its food and rider cost pays this on top of delivery; adding
     * ₹addToWaive more food removes it. Checkout charges the same amount.
     */
    @PostMapping("/long-distance-fee")
    public Map<String, Object> longDistanceFee(@RequestBody Map<String, Object> body) {
        String phone = body.get("mobileNumber") != null ? body.get("mobileNumber").toString() : null;
        Double km = body.get("distanceKm") instanceof Number n ? n.doubleValue() : null;
        double charge = body.get("deliveryCharge") instanceof Number n ? n.doubleValue() : 0.0;
        java.util.List<com.swadmahal.service.ProfitFloor.Line> lines = new java.util.ArrayList<>();
        if (body.get("items") instanceof java.util.List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || m.get("productId") == null || !(m.get("quantity") instanceof Number q)) continue;
                String id = m.get("productId").toString();
                Integer price = menuService.effectivePrice(id, true);
                if (price != null && q.intValue() > 0) lines.add(new com.swadmahal.service.ProfitFloor.Line(id, q.intValue(), price));
            }
        }
        int fee = km == null ? 0 : profitFloor.extraCharge(lines, km, charge, profitFloor.stage(phone));
        return Map.of("fee", fee, "addToWaive", profitFloor.addToWaive(lines, fee));
    }
}
