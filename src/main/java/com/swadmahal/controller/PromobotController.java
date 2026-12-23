package com.swadmahal.controller;

import com.swadmahal.service.OfferBudget;
import com.swadmahal.service.PromobotService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Promobot settings and results for the partner app.
 *
 * GET   /v1/promobot                    settings, rules with 30-day results, latest offers
 * PATCH /v1/promobot                    {enabled?, budgetPct?, weeklyBudget? (minimum ₹ per 7 days), cooldownDays?}
 * PATCH /v1/promobot/rules/{key}        {enabled?, discountPercent?, capRupees?, minOrder?, validHours?, sendAt?, title?, body?}
 * POST  /v1/promobot/rules/{key}/test   {phone} — send this offer to one number now
 * POST  /v1/promobot/rules/{key}/run    run the rule now (if Promobot is on)
 */
@RestController
@RequestMapping("/promobot")
@RequiredArgsConstructor
public class PromobotController {

    private final PromobotService promobot;
    private final OfferBudget budget;

    @GetMapping
    public Map<String, Object> get() {
        PromobotService.Settings s = promobot.settings();
        Map<String, Map<String, Number>> stats = promobot.stats(30);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.enabled());
        out.put("cooldownDays", s.cooldownDays());
        // weeklyBudget = this week's budget (% of gross sales, at least the minimum); spentThisWeek = all offers, last 7 days.
        out.putAll(budget.status().toMap());
        out.put("rules", promobot.rules().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", r.key());
            m.put("label", r.label());
            m.put("description", r.description());
            m.put("enabled", r.enabled());
            m.put("discountPercent", r.discountPercent());
            m.put("capRupees", r.capRupees());
            m.put("minOrder", r.minOrder());
            m.put("validHours", r.validHours());
            m.put("sendAt", r.sendAt());
            m.put("title", r.title());
            m.put("body", r.body());
            m.put("stats30", stats.getOrDefault(r.key(), Map.of()));
            return m;
        }).toList());
        out.put("recent", promobot.recent(30));
        return out;
    }

    @PatchMapping
    public ResponseEntity<?> update(@RequestBody Map<String, Object> body) {
        return wrap(() -> promobot.updateSettings(body));
    }

    @PatchMapping("/rules/{key}")
    public ResponseEntity<?> updateRule(@PathVariable String key, @RequestBody Map<String, Object> body) {
        return wrap(() -> promobot.updateRule(key, body));
    }

    @PostMapping("/rules/{key}/test")
    public ResponseEntity<?> test(@PathVariable String key, @RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(Map.of("ok", true, "code", promobot.test(key, String.valueOf(body.get("phone")))));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/rules/{key}/run")
    public ResponseEntity<?> run(@PathVariable String key) {
        try {
            PromobotService.Settings s = promobot.settings();
            if (!s.enabled()) return ResponseEntity.badRequest().body(Map.of("error", "Switch Promobot on first"));
            return ResponseEntity.ok(Map.of("ok", true, "sent", promobot.run(promobot.rule(key), s)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private ResponseEntity<?> wrap(Runnable r) {
        try {
            r.run();
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }
}
