package com.swadmahal.controller;

import com.swadmahal.service.FreebieService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * GET    /v1/freebies          live freebies for the customer app
 * GET    /v1/freebies/all      {enabled, freebies: [...]} (partner app)
 * PATCH  /v1/freebies/settings {enabled} — master switch
 * POST   /v1/freebies          {outletId, menuItemId, minOrder, firstOrderOnly?}
 * PATCH  /v1/freebies/{id}     {active?, minOrder?, firstOrderOnly?, menuItemId?}
 * DELETE /v1/freebies/{id}
 */
@RestController
@RequestMapping("/freebies")
@RequiredArgsConstructor
public class FreebieController {

    private final FreebieService freebies;

    @GetMapping
    public List<Map<String, Object>> live() {
        return freebies.live();
    }

    @GetMapping("/all")
    public Map<String, Object> all() {
        return Map.of("enabled", freebies.enabled(), "freebies", freebies.all());
    }

    @PatchMapping("/settings")
    public Map<String, Object> settings(@RequestBody Map<String, Object> body) {
        if (body.get("enabled") instanceof Boolean b) freebies.setEnabled(b);
        return Map.of("enabled", freebies.enabled());
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(freebies.create(body));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable long id, @RequestBody Map<String, Object> body) {
        try {
            freebies.update(id, body);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id) {
        freebies.delete(id);
        return Map.of("ok", true);
    }
}
