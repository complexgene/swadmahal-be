package com.swadmahal.controller;

import com.swadmahal.filter.RiderJwtFilter;
import com.swadmahal.model.Rider;
import com.swadmahal.repository.RiderRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Rider operational endpoints — all require a valid JWT (enforced by RiderJwtFilter).
 *
 * GET  /rider/api/rider/profile   — fetch own profile
 * POST /rider/api/rider/online    — go online (status → AVAILABLE)
 * POST /rider/api/rider/offline   — go offline (status → OFFLINE)
 * POST /rider/api/rider/location  — update last known GPS position
 * POST /rider/api/rider/fcm-token — save FCM push token
 */
@Slf4j
@RestController
@RequestMapping("/rider/api/rider")
@RequiredArgsConstructor
public class RiderController {

    private final RiderRepository riderRepository;

    @GetMapping("/profile")
    public ResponseEntity<?> getProfile(HttpServletRequest req) {
        Rider rider = getRider(req);
        if (rider == null) return unauthorized();
        return ResponseEntity.ok(toProfile(rider));
    }

    @PostMapping("/online")
    public ResponseEntity<?> goOnline(HttpServletRequest req) {
        Rider rider = getRider(req);
        if (rider == null) return unauthorized();
        rider.setStatus("AVAILABLE");
        rider.setLastSeenAt(LocalDateTime.now());
        riderRepository.save(rider);
        log.info("[Rider] {} ({}) is now ONLINE", rider.getName(), rider.getId());
        return ResponseEntity.ok(toProfile(rider));
    }

    @PostMapping("/offline")
    public ResponseEntity<?> goOffline(HttpServletRequest req) {
        Rider rider = getRider(req);
        if (rider == null) return unauthorized();
        rider.setStatus("OFFLINE");
        rider.setLastSeenAt(LocalDateTime.now());
        riderRepository.save(rider);
        log.info("[Rider] {} ({}) is now OFFLINE", rider.getName(), rider.getId());
        return ResponseEntity.ok(toProfile(rider));
    }

    @PostMapping("/location")
    public ResponseEntity<?> updateLocation(HttpServletRequest req,
                                             @RequestBody Map<String, Double> body) {
        Rider rider = getRider(req);
        if (rider == null) return unauthorized();
        Double lat = body.get("latitude");
        Double lng = body.get("longitude");
        if (lat != null) rider.setLastLatitude(lat);
        if (lng != null) rider.setLastLongitude(lng);
        rider.setLastSeenAt(LocalDateTime.now());
        riderRepository.save(rider);
        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/fcm-token")
    public ResponseEntity<?> saveFcmToken(HttpServletRequest req,
                                           @RequestBody Map<String, String> body) {
        Rider rider = getRider(req);
        if (rider == null) return unauthorized();
        String token = body.get("token");
        if (token != null && !token.isBlank()) {
            rider.setFcmToken(token);
            riderRepository.save(rider);
            log.info("[Rider] FCM token updated for riderId={}", rider.getId());
        }
        return ResponseEntity.ok(Map.of("success", true));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Rider getRider(HttpServletRequest req) {
        Object attr = req.getAttribute(RiderJwtFilter.ATTR_RIDER_ID);
        if (attr == null) return null;
        long riderId = (Long) attr;
        return riderRepository.findById(riderId).orElse(null);
    }

    private Map<String, Object> toProfile(Rider r) {
        return Map.of(
            "id",              r.getId(),
            "name",            r.getName() != null ? r.getName() : "",
            "email",           r.getEmail() != null ? r.getEmail() : "",
            "phone",           r.getPhone(),
            "status",          r.getStatus(),
            "lastLatitude",    r.getLastLatitude() != null ? r.getLastLatitude() : 0.0,
            "lastLongitude",   r.getLastLongitude() != null ? r.getLastLongitude() : 0.0,
            "totalEarnings",   r.getTotalEarnings(),
            "profileImageUrl", r.getProfileImageUrl() != null ? r.getProfileImageUrl() : ""
        );
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("success", false, "message", "Unauthorized"));
    }
}
