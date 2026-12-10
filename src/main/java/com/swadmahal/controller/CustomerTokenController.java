package com.swadmahal.controller;

import com.swadmahal.model.CustomerFcmToken;
import com.swadmahal.model.GuestPushDevice;
import com.swadmahal.repository.GuestPushDeviceRepository;
import com.swadmahal.repository.CustomerFcmTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * POST /v1/customer/fcm-token — customer app registers its FCM token after
 * login, keyed by mobile number. Powers the broadcast-to-all-customers promo
 * feature in the partner app's Settings tab.
 */
@RestController
@RequestMapping("/customer")
@RequiredArgsConstructor
public class CustomerTokenController {

    private final CustomerFcmTokenRepository tokenRepo;
    private final GuestPushDeviceRepository guestRepo;

    @PostMapping("/fcm-token")
    public ResponseEntity<Map<String, String>> registerToken(@RequestBody Map<String, String> body) {
        String mobileNumber = body.get("mobileNumber");
        String token = body.get("token");
        if (mobileNumber == null || mobileNumber.isBlank() || token == null || token.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "mobileNumber and token required"));
        }
        CustomerFcmToken entry = tokenRepo.findByMobileNumber(mobileNumber).orElseGet(CustomerFcmToken::new);
        entry.setMobileNumber(mobileNumber);
        entry.setFcmToken(token);
        String platform = body.get("platform");
        if ("android".equals(platform) || "ios".equals(platform)) entry.setPlatform(platform);
        tokenRepo.save(entry);
        guestRepo.deleteByFcmToken(token);           // this device is no longer a guest
        return ResponseEntity.ok(Map.of("status", "registered"));
    }

    /**
     * POST /v1/customer/device-token {visitorId, token, platform} — app 1.0.43+
     * registers for push before login, so offers reach guests too.
     */
    @PostMapping("/device-token")
    public ResponseEntity<Map<String, String>> registerGuest(@RequestBody Map<String, String> body) {
        String visitorId = body.get("visitorId");
        String token = body.get("token");
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64
                || token == null || token.isBlank() || token.length() > 512) {
            return ResponseEntity.badRequest().body(Map.of("error", "visitorId and token required"));
        }
        GuestPushDevice d = guestRepo.findByVisitorId(visitorId).orElseGet(GuestPushDevice::new);
        d.setVisitorId(visitorId);
        d.setFcmToken(token);
        String platform = body.get("platform");
        if ("android".equals(platform) || "ios".equals(platform)) d.setPlatform(platform);
        guestRepo.save(d);
        return ResponseEntity.ok(Map.of("status", "registered"));
    }
}
