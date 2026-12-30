package com.swadmahal.controller;

import com.swadmahal.service.DeliveryChargeService;
import com.swadmahal.service.MenuService;
import com.swadmahal.service.OutletBrandService;
import com.swadmahal.service.ProfitFloor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Partner app → Settings → "Profit & discounts": how the biggest discount
 * an order can carry is worked out, so staff see exactly what the offers do.
 *
 * GET   /v1/profit-floor                  rule, settings, delivery pay/charge, per-outlet margins and examples
 * PATCH /v1/profit-floor                  {makingCostPct?, feeMinProfit?, maxDiscountPct?, firstFloor?, growingFloor?,
 *                                         growingUpTo?, regularKeepPct?, firstMaxDiscountPct?, firstNoFee?}
 * GET   /v1/profit-floor/items?outlet=x   every online item: price, cost (and where it comes from), margin
 * POST  /v1/profit-floor/check            {outlet, orderValue, distanceKm} or {items:[{productId,quantity}], distanceKm}
 */
@RestController
@RequestMapping("/profit-floor")
@RequiredArgsConstructor
public class ProfitFloorController {

    private final ProfitFloor floor;
    private final DeliveryChargeService delivery;
    private final OutletBrandService outlets;
    private final MenuService menuService;
    private final com.swadmahal.service.OfferLadder ladder;

    @GetMapping
    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>(floor.settings().toMap());
        out.put("policy", floor.policy().toMap());
        DeliveryChargeService.RiderSettings r = delivery.riderSettings();
        out.put("riderPay", Map.of("baseFee", r.baseFee(), "baseKm", r.baseKm(), "perKmRate", r.perKmRate()));
        DeliveryChargeService.Settings c = delivery.settings();
        out.put("deliveryCharge", Map.of("enabled", c.enabled(), "freeKm", c.freeKm(), "perKmRate", c.perKmRate()));
        Map<String, Map<String, Object>> summary = floor.outletSummary();
        List<Map<String, Object>> list = new ArrayList<>();
        for (OutletBrandService.Outlet o : outlets.active()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.id());
            m.put("name", o.name());
            m.putAll(summary.getOrDefault(o.id(), Map.of()));
            m.put("costLike", floor.costLike().get(o.id()));
            m.put("offers", ladder.live().getOrDefault(o.id(), List.of()));
            List<Map<String, Object>> examples = new ArrayList<>();
            for (double[] e : new double[][]{{149, 2}, {299, 3}, {499, 5}}) {
                Map<String, Object> b = floor.breakdown(o.id(), e[0], e[1], charge(e[1]));
                b.put("orderValue", (int) e[0]);
                examples.add(b);
            }
            m.put("examples", examples);
            list.add(m);
        }
        out.put("outlets", list);
        out.put("ladderEnabled", ladder.enabled());
        out.put("ladderRotation", ladder.rotationOn());
        out.put("ladderToday", ladder.today().label());
        return out;
    }

    @PatchMapping
    public ResponseEntity<?> update(@RequestBody Map<String, Object> body) {
        try {
            Integer min = body.get("minProfit") instanceof Number n ? n.intValue() : null;
            Integer making = body.get("makingCostPct") instanceof Number n ? n.intValue() : null;
            Integer fee = body.get("feeMinProfit") instanceof Number n ? n.intValue() : null;
            Integer cap = body.get("maxDiscountPct") instanceof Number n ? n.intValue() : null;
            floor.updatePolicy(
                    body.get("firstFloor") instanceof Number n ? n.intValue() : null,
                    body.get("growingFloor") instanceof Number n ? n.intValue() : null,
                    body.get("growingUpTo") instanceof Number n ? n.intValue() : null,
                    body.get("regularKeepPct") instanceof Number n ? n.intValue() : null,
                    body.get("firstMaxDiscountPct") instanceof Number n ? n.intValue() : null,
                    body.get("firstNoFee") instanceof Boolean b ? b : null);
            Map<String, Object> r = new LinkedHashMap<>(floor.updateSettings(min, making, fee, cap).toMap());
            r.put("policy", floor.policy().toMap());
            ladder.sync();
            return ResponseEntity.ok(r);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * PATCH /v1/profit-floor/ladder {enabled?, rotation?, variant?} — shop offers on/off,
     * daily rotation of offer sets on/off, and the set to keep while rotation is off.
     */
    @PatchMapping("/ladder")
    public Map<String, Object> ladder(@RequestBody Map<String, Object> body) {
        if (body.get("enabled") instanceof Boolean b) ladder.setEnabled(b);
        if (body.get("rotation") instanceof Boolean || body.get("variant") != null) {
            ladder.setRotation(body.get("rotation") instanceof Boolean r ? r : null,
                    body.get("variant") == null ? null : body.get("variant").toString());
        } else if (!(body.get("enabled") instanceof Boolean)) {
            ladder.sync();
        }
        return rotation();
    }

    /** GET /v1/profit-floor/ladder/rotation — today's set, rotation on/off, all sets and how each did. */
    @GetMapping("/ladder/rotation")
    public Map<String, Object> rotation() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", ladder.enabled());
        m.put("rotation", ladder.rotationOn());
        com.swadmahal.service.OfferLadder.Variant v = ladder.today();
        m.put("today", Map.of("variant", v.name(), "label", v.label(), "description", v.description()));
        m.put("results", ladder.results(63));
        return m;
    }

    /** PATCH /v1/profit-floor/outlets/{id} {costLike: "swadmahal" | null} — use another outlet's costing. */
    @PatchMapping("/outlets/{id}")
    public Map<String, Object> setCostLike(@PathVariable String id, @RequestBody Map<String, Object> body) {
        Object like = body.get("costLike");
        floor.setCostLike(id, like == null ? null : like.toString());
        ladder.sync();
        return Map.of("ok", true);
    }

    @GetMapping("/items")
    public List<Map<String, Object>> items(@RequestParam(required = false) String outlet) {
        return floor.items(outlet);
    }

    @PostMapping("/check")
    public Map<String, Object> check(@RequestBody Map<String, Object> body) {
        Double km = body.get("distanceKm") instanceof Number n ? n.doubleValue() : null;
        double paid = km != null ? charge(km) : 0;
        if (body.get("items") instanceof List<?> list && !list.isEmpty()) {
            List<ProfitFloor.Line> lines = new ArrayList<>();
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || m.get("productId") == null || !(m.get("quantity") instanceof Number q)) continue;
                String id = m.get("productId").toString();
                Integer price = menuService.effectivePrice(id, true);
                if (price != null && q.intValue() > 0) lines.add(new ProfitFloor.Line(id, q.intValue(), price));
            }
            return floor.breakdown(lines, km, paid);
        }
        String outlet = body.get("outlet") != null ? body.get("outlet").toString() : OutletBrandService.DEFAULT_OUTLET;
        double value = body.get("orderValue") instanceof Number n ? n.doubleValue() : 0;
        return floor.breakdown(outlet, value, km, paid);
    }

    /** What the customer pays for delivery at [km] (0 when charging is off). */
    private double charge(double km) {
        DeliveryChargeService.Settings s = delivery.settings();
        if (!s.enabled() || km <= s.freeKm()) return 0;
        return Math.ceil(km - s.freeKm()) * s.perKmRate();
    }
}
