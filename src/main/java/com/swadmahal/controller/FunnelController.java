package com.swadmahal.controller;

import com.swadmahal.model.FunnelEvent;
import com.swadmahal.service.FunnelService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * POST /v1/funnel/events {visitorId, stage, platform} — customer app, once per stage per day
 * (with the customer's login token when logged in, so the phone is known).
 * GET  /v1/funnel?date=YYYY-MM-DD — partner app's Funnel tab (default: yesterday, IST).
 */
@RestController
@RequestMapping("/funnel")
@RequiredArgsConstructor
public class FunnelController {

    private final FunnelService funnelService;
    private final com.swadmahal.service.CustomerJwtService customerJwtService;

    @PostMapping("/events")
    public ResponseEntity<?> record(@RequestBody Map<String, String> body,
                                    @RequestHeader(value = "Authorization", required = false) String authorization) {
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
        String phone = authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
        funnelService.record(visitorId, stage, platform, phone);
        return ResponseEntity.noContent().build();
    }

    /**
     * GET /v1/funnel/people?from=&to= — identified customers over a range with
     * their furthest step and whether they ordered (default: last 7 days, IST).
     */
    @GetMapping("/people")
    public ResponseEntity<FunnelService.People> people(@RequestParam(required = false) String from,
                                                       @RequestParam(required = false) String to) {
        LocalDate end = to == null || to.isBlank() ? LocalDate.now(FunnelService.IST) : LocalDate.parse(to);
        LocalDate start = from == null || from.isBlank() ? end.minusDays(6) : LocalDate.parse(from);
        return ResponseEntity.ok(funnelService.people(start, end));
    }

    /** GET /v1/funnel/dropoffs?date= — used the app that day but didn't order (default: today, IST). */
    @GetMapping("/dropoffs")
    public ResponseEntity<FunnelService.DropOffs> dropOffs(@RequestParam(required = false) String date) {
        LocalDate day = date == null || date.isBlank() ? LocalDate.now(FunnelService.IST) : LocalDate.parse(date);
        return ResponseEntity.ok(funnelService.dropOffs(day));
    }

    @GetMapping
    public ResponseEntity<FunnelService.Funnel> funnel(@RequestParam(required = false) String date) {
        LocalDate day = date == null || date.isBlank()
                ? LocalDate.now(FunnelService.IST).minusDays(1)
                : LocalDate.parse(date);
        return ResponseEntity.ok(funnelService.funnel(day));
    }
}
