package com.swadmahal.controller;

import com.swadmahal.model.IosWaitlistEntry;
import com.swadmahal.repository.IosWaitlistRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * POST /v1/waitlist/ios {phone, name} — the website's "Notify me" for the
 * iPhone app. Staff message the list from the partner app's Reach tab
 * ("iPhone waitlist" filter) once the app is live.
 */
@Slf4j
@RestController
@RequestMapping("/waitlist")
@RequiredArgsConstructor
public class WaitlistController {

    private final IosWaitlistRepository waitlistRepo;

    @PostMapping("/ios")
    public ResponseEntity<?> join(@RequestBody Map<String, String> body) {
        String digits = String.valueOf(body.get("phone")).replaceAll("[^0-9]", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (!digits.matches("[6-9][0-9]{9}")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please enter a valid 10-digit mobile number"));
        }
        String name = body.get("name") == null ? null : body.get("name").trim();
        if (name != null && name.length() > 100) name = name.substring(0, 100);
        if (!waitlistRepo.existsByPhone(digits)) {
            IosWaitlistEntry e = new IosWaitlistEntry();
            e.setPhone(digits);
            e.setName(name == null || name.isBlank() ? null : name);
            e.setCreatedAt(LocalDateTime.now());
            try {
                waitlistRepo.save(e);
                log.info("[Waitlist] iPhone waitlist +1 ({}…)", digits.substring(0, 2));
            } catch (DataIntegrityViolationException dup) {
                // joined twice at once — already on the list
            }
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
