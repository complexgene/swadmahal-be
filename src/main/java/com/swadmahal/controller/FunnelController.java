package com.swadmahal.controller;

import com.swadmahal.model.FunnelEvent;
import com.swadmahal.service.FunnelService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * POST /v1/funnel/events {visitorId, stage, platform} — customer app, once per stage per day.
 * GET  /v1/funnel?date=YYYY-MM-DD — partner app's Funnel tab (default: yesterday, IST).
 */
@RestController
@RequestMapping("/funnel")
@RequiredArgsConstructor
public class FunnelController {

    private final FunnelService funnelService;

    @PostMapping("/events")
    public ResponseEntity<?> record(@RequestBody Map<String, String> body) {
        String visitorId = body.get("visitorId");
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            return ResponseEntity.badRequest().body(Map.of("error", "visitorId required"));
        }
        FunnelEvent.Stage stage;
        try {
            stage = FunnelEvent.Stage.valueOf(String.valueOf(body.get("stage")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "unknown stage"));
        }
        String platform = body.get("platform");
        if (platform != null && platform.length() > 10) platform = platform.substring(0, 10);
        funnelService.record(visitorId, stage, platform);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<FunnelService.Funnel> funnel(@RequestParam(required = false) String date) {
        LocalDate day = date == null || date.isBlank()
                ? LocalDate.now(FunnelService.IST).minusDays(1)
                : LocalDate.parse(date);
        return ResponseEntity.ok(funnelService.funnel(day));
    }
}
