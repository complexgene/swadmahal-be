package com.swadmahal.controller;

import com.swadmahal.service.FreebieService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * GET    /v1/freebies          live freebies for the customer app
 * GET    /v1/freebies/all      every freebie (partner app)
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
    public List<Map<String, Object>> all() {
        return freebies.all();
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
