package com.swadmahal.controller;

import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.ReferralService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Invite & earn.
 * GET  /v1/referral/me — customer's code, points and share text (needs the login token)
 * POST /v1/referral/apply {code, deviceId} — new customer enters a friend's code
 * GET  /v1/referral/admin — partner app: who invited whom, points earned and spent
 */
@RestController
@RequestMapping("/referral")
@RequiredArgsConstructor
public class ReferralController {

    private final ReferralService referralService;
    private final CustomerJwtService customerJwtService;

    @GetMapping("/me")
    public ResponseEntity<?> me(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = phone(authorization);
        if (phone == null) return ResponseEntity.status(401).body(Map.of("error", "Please log in"));
        return ResponseEntity.ok(referralService.summary(phone));
    }

    @PostMapping("/apply")
    public ResponseEntity<?> apply(@RequestHeader(value = "Authorization", required = false) String authorization,
                                   @RequestBody Map<String, String> body) {
        String phone = phone(authorization);
        if (phone == null) return ResponseEntity.status(401).body(Map.of("error", "Please log in"));
        try {
            return ResponseEntity.ok(referralService.applyCode(phone, body.get("code"), body.get("deviceId")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/admin")
    public ResponseEntity<ReferralService.AdminSummary> admin() {
        return ResponseEntity.ok(referralService.adminSummary());
    }

    private String phone(String authorization) {
        return authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
    }
}
