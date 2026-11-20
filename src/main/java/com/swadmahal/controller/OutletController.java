package com.swadmahal.controller;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.RiderOtpService;
import com.swadmahal.service.OutletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * GET   /v1/outlet/status    — customer app: are we taking orders right now?
 * PATCH /v1/outlet/settings  — partner app: { openTime, closeTime, mode }
 */
@Slf4j
@RestController
@RequestMapping("/outlet")
@RequiredArgsConstructor
public class OutletController {

    private final OutletService outletService;
    private final CustomerJwtService customerJwtService;

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
        return ResponseEntity.ok(outletService.status(RiderOtpService.REVIEWER_PHONE.equals(phone)));
    }

    @PatchMapping("/settings")
    public ResponseEntity<Map<String, Object>> update(@RequestBody Map<String, String> body) {
        try {
            MenuConfig cfg = outletService.update(body.get("openTime"), body.get("closeTime"), body.get("mode"));
            log.info("[Outlet] settings updated — mode={}, hours={}-{}",
                    cfg.getOutletMode(), cfg.getOutletOpenTime(), cfg.getOutletCloseTime());
            return ResponseEntity.ok(outletService.status(false));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
