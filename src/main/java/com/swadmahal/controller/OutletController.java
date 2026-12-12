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
 * PATCH /v1/outlet/settings  — partner app: { openTime, closeTime, mode, minOrderEnabled, minOrderAmount }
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
    public ResponseEntity<Map<String, Object>> update(@RequestBody Map<String, Object> body) {
        try {
            Object enabled = body.get("minOrderEnabled");
            Object amount = body.get("minOrderAmount");
            MenuConfig cfg = outletService.update(
                    (String) body.get("openTime"), (String) body.get("closeTime"), (String) body.get("mode"),
                    enabled == null ? null : Boolean.valueOf(enabled.toString()),
                    amount == null ? null : (int) Double.parseDouble(amount.toString()));
            log.info("[Outlet] settings updated — mode={}, hours={}-{}, minOrder={} ({})",
                    cfg.getOutletMode(), cfg.getOutletOpenTime(), cfg.getOutletCloseTime(),
                    cfg.getMinOrderAmount(), cfg.isMinOrderEnabled() ? "on" : "off");
            return ResponseEntity.ok(outletService.status(false));
        } catch (IllegalArgumentException | ClassCastException | java.time.format.DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
