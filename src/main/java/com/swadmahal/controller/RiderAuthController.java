package com.swadmahal.controller;

import com.swadmahal.model.Rider;
import com.swadmahal.repository.RiderRepository;
import com.swadmahal.service.RiderJwtService;
import com.swadmahal.service.RiderOtpService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Rider authentication endpoints.
 *
 * All paths live under /rider/api/auth so nginx can proxy
 * https://sastabazaarcafe.in/rider/ → backend /v1/rider/
 * giving full paths: /v1/rider/api/auth/...
 *
 * POST /rider/api/auth/otp/send      — send OTP via Twilio Verify
 * POST /rider/api/auth/otp/verify    — verify OTP → JWT or tempToken for new riders
 * POST /rider/api/auth/register      — create rider account (requires tempToken)
 * POST /rider/api/auth/upload-image  — upload profile/aadhar image to local disk
 */
@Slf4j
@RestController
@RequestMapping("/rider/api/auth")
@RequiredArgsConstructor
public class RiderAuthController {

    private final RiderOtpService otpService;
    private final RiderJwtService jwtService;
    private final RiderRepository riderRepository;

    @Value("${rider.upload.dir:/var/www/swadmahal-web/rider-uploads}")
    private String uploadDir;

    @Value("${rider.upload.base-url:https://sastabazaarcafe.in/rider-uploads}")
    private String uploadBaseUrl;

    // ── POST /rider/api/auth/otp/send ─────────────────────────────────────────

    @PostMapping("/otp/send")
    public ResponseEntity<Map<String, Object>> sendOtp(@RequestBody Map<String, String> body) {
        String phone = body.getOrDefault("phone", "").trim();
        log.info("[RiderAuth] OTP send request for phone={}", phone);

        if (!phone.matches("\\d{10}")) {
            return badRequest("Invalid phone number. Must be 10 digits.");
        }

        try {
            otpService.sendOtp(phone);
            return ok(Map.of("success", true, "message", "OTP sent"));
        } catch (Exception e) {
            log.error("[RiderAuth] OTP send failed for {}: {}", phone, e.getMessage());
            return serverError("Failed to send OTP. Please try again.");
        }
    }

    // ── POST /rider/api/auth/otp/verify ──────────────────────────────────────

    @PostMapping("/otp/verify")
    public ResponseEntity<Map<String, Object>> verifyOtp(@RequestBody Map<String, String> body) {
        String phone = body.getOrDefault("phone", "").trim();
        String code  = body.getOrDefault("code",  "").trim();
        log.info("[RiderAuth] OTP verify request for phone={}", phone);

        if (!phone.matches("\\d{10}")) {
            return badRequest("Invalid phone number.");
        }
        if (code.length() != 6 || !code.matches("\\d{6}")) {
            return badRequest("OTP must be 6 digits.");
        }

        boolean valid = otpService.verifyOtp(phone, code);
        if (!valid) {
            Map<String, Object> resp = new HashMap<>();
            resp.put("success", false);
            resp.put("message", "Invalid or expired OTP.");
            return ResponseEntity.ok(resp);
        }

        // OTP verified — check if rider already exists
        Optional<Rider> existing = riderRepository.findByPhone(phone);

        if (existing.isPresent()) {
            Rider rider = existing.get();
            String token = jwtService.generateToken(rider.getId(), rider.getPhone());
            log.info("[RiderAuth] Existing rider verified: riderId={}", rider.getId());

            Map<String, Object> resp = new HashMap<>();
            resp.put("success",    true);
            resp.put("token",      token);
            resp.put("riderId",    rider.getId());
            resp.put("name",       rider.getName());
            resp.put("phone",      rider.getPhone());
            resp.put("isNewRider", false);
            resp.put("tempToken",  null);
            return ResponseEntity.ok(resp);
        } else {
            // New rider — issue a short-lived temp token for registration
            String tempToken = jwtService.generateTempToken(phone);
            log.info("[RiderAuth] New rider phone verified: {}", phone);

            Map<String, Object> resp = new HashMap<>();
            resp.put("success",    true);
            resp.put("token",      null);
            resp.put("riderId",    null);
            resp.put("name",       null);
            resp.put("phone",      phone);
            resp.put("isNewRider", true);
            resp.put("tempToken",  tempToken);
            return ResponseEntity.ok(resp);
        }
    }

    // ── POST /rider/api/auth/register ─────────────────────────────────────────
    // Requires: Authorization: Bearer <tempToken>

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(
            HttpServletRequest request,
            @RequestBody Map<String, String> body) {

        String tempToken = extractBearerToken(request);
        if (tempToken == null) {
            return ResponseEntity.status(401)
                    .body(Map.of("success", false, "message", "Missing or invalid Authorization header."));
        }

        String phone = jwtService.validateTempTokenAndGetPhone(tempToken);
        if (phone == null) {
            return ResponseEntity.status(401)
                    .body(Map.of("success", false, "message", "Invalid or expired registration token. Please re-verify your OTP."));
        }

        String name = body.getOrDefault("name", "").trim();
        if (name.isBlank()) {
            return badRequest("Name is required.");
        }

        // Prevent duplicate registration (race condition guard)
        Optional<Rider> existingRider = riderRepository.findByPhone(phone);
        if (existingRider.isPresent()) {
            Rider rider = existingRider.get();
            String token = jwtService.generateToken(rider.getId(), rider.getPhone());
            log.info("[RiderAuth] Register called but rider already exists: riderId={}", rider.getId());
            Map<String, Object> resp = new HashMap<>();
            resp.put("success",    true);
            resp.put("token",      token);
            resp.put("riderId",    rider.getId());
            resp.put("name",       rider.getName());
            resp.put("phone",      rider.getPhone());
            resp.put("isNewRider", false);
            return ResponseEntity.ok(resp);
        }

        Rider rider = new Rider();
        rider.setPhone(phone);
        rider.setName(name);
        rider.setActive(true);
        rider.setApproved(false);
        rider = riderRepository.save(rider);
        log.info("[RiderAuth] New rider created: riderId={}, phone={}", rider.getId(), phone);

        String token = jwtService.generateToken(rider.getId(), rider.getPhone());

        Map<String, Object> resp = new HashMap<>();
        resp.put("success",    true);
        resp.put("token",      token);
        resp.put("riderId",    rider.getId());
        resp.put("name",       rider.getName());
        resp.put("phone",      rider.getPhone());
        resp.put("isNewRider", true);
        return ResponseEntity.ok(resp);
    }

    // ── POST /rider/api/auth/upload-image ─────────────────────────────────────
    // Multipart: file (image), type ("profile" | "aadhar")
    // Saves to local disk; no auth required (rider may not have a token yet during onboarding)

    @PostMapping("/upload-image")
    public ResponseEntity<Map<String, Object>> uploadImage(
            @RequestPart("file") MultipartFile file,
            @RequestPart("type") String type) {

        if (file.isEmpty()) {
            return badRequest("File is empty.");
        }

        String originalName = StringUtils.cleanPath(file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload.jpg");
        String ext          = originalName.contains(".") ? originalName.substring(originalName.lastIndexOf('.')) : ".jpg";
        String filename     = type.replaceAll("[^a-zA-Z0-9]", "") + "_" + UUID.randomUUID() + ext;

        try {
            Path uploadPath = Paths.get(uploadDir);
            Files.createDirectories(uploadPath);
            Path dest = uploadPath.resolve(filename);
            Files.copy(file.getInputStream(), dest, StandardCopyOption.REPLACE_EXISTING);
            log.info("[RiderAuth] Image uploaded: {}", dest);

            String url = uploadBaseUrl + "/" + filename;
            return ResponseEntity.ok(Map.of("url", url));
        } catch (IOException e) {
            log.error("[RiderAuth] Image upload failed: {}", e.getMessage());
            return serverError("Failed to upload image.");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        return null;
    }

    private ResponseEntity<Map<String, Object>> ok(Map<String, Object> body) {
        return ResponseEntity.ok(body);
    }

    private ResponseEntity<Map<String, Object>> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of("success", false, "message", message));
    }

    private ResponseEntity<Map<String, Object>> serverError(String message) {
        return ResponseEntity.internalServerError().body(Map.of("success", false, "message", message));
    }
}
