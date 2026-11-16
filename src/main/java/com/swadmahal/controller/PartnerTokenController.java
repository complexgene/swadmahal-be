package com.swadmahal.controller;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import com.swadmahal.service.FcmService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * POST /v1/partner/fcm-token   — partner app registers its FCM token on startup
 * GET  /v1/partner/pin         — returns the current partner PIN
 * POST /v1/partner/pin         — updates the partner PIN (owner use via Postman)
 */
@RestController
@RequestMapping("/partner")
@RequiredArgsConstructor
public class PartnerTokenController {

    private final FcmService fcmService;
    private final MenuConfigRepository menuConfigRepository;

    @PostMapping("/fcm-token")
    public ResponseEntity<Map<String, String>> registerToken(@RequestBody Map<String, String> body) {
        String token = body.get("token");
        if (token == null || token.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "token required"));
        }
        fcmService.registerToken(token);
        return ResponseEntity.ok(Map.of("status", "registered"));
    }

    @GetMapping("/pin")
    public ResponseEntity<Map<String, String>> getPin() {
        MenuConfig config = menuConfigRepository.findById(1)
                .orElseGet(() -> {
                    MenuConfig defaults = new MenuConfig();
                    return menuConfigRepository.save(defaults);
                });
        return ResponseEntity.ok(Map.of("pin", config.getPartnerPin()));
    }

    /** Called by any partner device when the alert notification is tapped — silences all devices. */
    @PostMapping("/silence")
    public ResponseEntity<Map<String, String>> silence() {
        fcmService.silenceAll();
        return ResponseEntity.ok(Map.of("status", "silenced"));
    }

    /** Called by swadmahal-rider when a new rider completes signup — alerts staff to review. */
    @PostMapping("/rider-signup-alert")
    public ResponseEntity<Map<String, String>> riderSignupAlert(@RequestBody Map<String, Object> body) {
        String name = String.valueOf(body.getOrDefault("name", "A rider"));
        fcmService.sendToPartner("New Rider Signup", name + " has signed up and needs approval.");
        return ResponseEntity.ok(Map.of("status", "sent"));
    }

    @PostMapping("/pin")
    public ResponseEntity<Map<String, String>> updatePin(@RequestBody Map<String, String> body) {
        String newPin = body.get("pin");
        if (newPin == null || !newPin.matches("\\d{4}")) {
            return ResponseEntity.badRequest().body(Map.of("error", "pin must be exactly 4 digits"));
        }
        MenuConfig config = menuConfigRepository.findById(1)
                .orElseGet(MenuConfig::new);
        config.setPartnerPin(newPin);
        menuConfigRepository.save(config);
        return ResponseEntity.ok(Map.of("pin", newPin));
    }
}
