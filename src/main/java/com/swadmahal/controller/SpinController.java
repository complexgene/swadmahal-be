package com.swadmahal.controller;

import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.SpinService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Spin & Win (see {@link SpinService}).
 *
 * Customer app (logged in):
 *   GET  /v1/spin         → {enabled, available, reason, prizes:[{id,label,color}]}
 *   POST /v1/spin         → the prize (drawn on the server), its coupon and the wheel index to stop at
 * Partner app (Offers → Spin & win):
 *   GET /v1/spin/config · PATCH /v1/spin/config · POST /v1/spin/prizes · PATCH/DELETE /v1/spin/prizes/{id}
 *   GET /v1/spin/report?days=30
 */
@RestController
@RequestMapping("/spin")
@RequiredArgsConstructor
public class SpinController {

    private final SpinService spins;
    private final CustomerJwtService jwt;

    private String phone(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        try {
            return jwt.validateAndGetPhone(authorization.substring(7));
        } catch (Exception e) {
            return null;
        }
    }

    @GetMapping
    public Map<String, Object> status(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = phone(authorization);
        SpinService.Settings s = spins.settings();
        String reason = spins.nextSpin(phone);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", s.enabled());
        m.put("loggedIn", phone != null);
        m.put("available", reason != null);
        m.put("reason", reason);
        m.put("validHours", s.validHours());
        m.put("prizes", spins.wheel().stream().map(p -> Map.of("id", p.id(), "label", p.label(), "color", p.color())).toList());
        return m;
    }

    @PostMapping
    public ResponseEntity<?> spin(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = phone(authorization);
        if (phone == null) return ResponseEntity.status(401).body(Map.of("error", "Log in to spin"));
        try {
            return ResponseEntity.ok(spins.spin(phone));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        SpinService.Settings s = spins.settings();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", s.enabled());
        m.put("welcomeSpin", s.welcomeSpin());
        m.put("orderSpin", s.orderSpin());
        m.put("dailySpin", s.dailySpin());
        m.put("validHours", s.validHours());
        m.put("prizes", spins.prizes().stream().map(SpinService.Prize::toMap).toList());
        return m;
    }

    @PatchMapping("/config")
    public ResponseEntity<?> updateConfig(@RequestBody Map<String, Object> body) {
        try {
            spins.updateSettings(body);
            return ResponseEntity.ok(config());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/prizes")
    public ResponseEntity<?> addPrize(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(spins.savePrize(null, body).toMap());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/prizes/{id}")
    public ResponseEntity<?> updatePrize(@PathVariable long id, @RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(spins.savePrize(id, body).toMap());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @DeleteMapping("/prizes/{id}")
    public ResponseEntity<Void> deletePrize(@PathVariable long id) {
        spins.deletePrize(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/report")
    public Map<String, Object> report(@RequestParam(defaultValue = "30") int days) {
        return spins.report(Math.max(1, Math.min(365, days)));
    }
}
