package com.swadmahal.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live numbers for the owner's phone widget.
 * POST /v1/live/ping {visitorId} — the customer app, about once a minute while the menu is open.
 * GET  /v1/live/stats — {viewingNow, ridersOnline}: installs that pinged in the
 * last 2 minutes, and riders who are available or out on a delivery.
 * Pings are kept in memory only — a restart just resets the count.
 */
@RestController
@RequestMapping("/live")
@RequiredArgsConstructor
public class LiveController {

    private static final Duration WINDOW = Duration.ofMinutes(2);

    private final JdbcTemplate jdbc;
    private final Map<String, Instant> lastPing = new ConcurrentHashMap<>();

    @PostMapping("/ping")
    public ResponseEntity<Void> ping(@RequestBody Map<String, String> body) {
        String id = body.get("visitorId");
        if (id != null && !id.isBlank() && id.length() <= 64) {
            lastPing.put(id, Instant.now());
            if (lastPing.size() > 10_000) prune();
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        prune();
        Integer riders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM riders WHERE status IN ('AVAILABLE', 'ON_DELIVERY')", Integer.class);
        return ResponseEntity.ok(Map.of(
                "viewingNow", lastPing.size(),
                "ridersOnline", riders == null ? 0 : riders,
                "at", Instant.now().toString()));
    }

    private void prune() {
        Instant cutoff = Instant.now().minus(WINDOW);
        lastPing.values().removeIf(t -> t.isBefore(cutoff));
    }
}
