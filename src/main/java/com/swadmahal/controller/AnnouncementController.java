package com.swadmahal.controller;

import com.swadmahal.service.AnnouncementService;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.FunnelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Announcement pop-ups (see {@link AnnouncementService}).
 *
 * Customer app:
 *   GET  /v1/announcements/current          → the pop-up to show now, or 204
 *   POST /v1/announcements/{id}/seen?tap=   → count a view or a button tap
 * Partner app (Settings → Announcements):
 *   GET /v1/announcements · POST · PATCH /{id} · DELETE /{id}
 *   POST /v1/announcements/image (multipart "file") → {"url"}
 */
@Slf4j
@RestController
@RequestMapping("/announcements")
@RequiredArgsConstructor
public class AnnouncementController {

    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;

    private final AnnouncementService announcements;
    private final CustomerJwtService customerJwtService;

    @Value("${app.announcement.upload-dir:/var/www/swadmahal-web/announcements}")
    private String uploadDir;

    @Value("${app.announcement.base-url:https://swadmhl.com/announcements}")
    private String uploadBaseUrl;

    @GetMapping("/current")
    public ResponseEntity<Map<String, Object>> current(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = null;
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                phone = customerJwtService.validateAndGetPhone(authorization.substring(7));
            } catch (Exception ignored) {
                // expired token: treat as not logged in
            }
        }
        return announcements.current(phone, LocalDateTime.now(FunnelService.IST))
                .map(a -> ResponseEntity.ok(a.toMap()))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{id}/seen")
    public ResponseEntity<Void> seen(@PathVariable long id, @RequestParam(defaultValue = "false") boolean tap) {
        announcements.count(id, tap);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return announcements.all().stream().map(AnnouncementService.Announcement::toMap).toList();
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(announcements.create(body).toMap());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable long id, @RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(announcements.update(id, body).toMap());
        } catch (NoSuchElementException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        announcements.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/image")
    public ResponseEntity<Map<String, Object>> uploadImage(@RequestPart("file") MultipartFile file) {
        if (file.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Empty file"));
        if (file.getSize() > MAX_IMAGE_BYTES) return ResponseEntity.badRequest().body(Map.of("error", "Picture is over 5 MB"));
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (!IMAGE_TYPES.contains(type)) {
            // Phones often send application/octet-stream: go by the file name ending.
            String n = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
            type = n.endsWith(".png") ? "image/png" : n.endsWith(".webp") ? "image/webp"
                    : n.endsWith(".jpg") || n.endsWith(".jpeg") ? "image/jpeg" : type;
        }
        if (!IMAGE_TYPES.contains(type)) return ResponseEntity.badRequest().body(Map.of("error", "Use a JPG, PNG or WebP picture"));
        String ext = switch (type) { case "image/png" -> ".png"; case "image/webp" -> ".webp"; default -> ".jpg"; };
        String name = "a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16) + ext;
        try {
            Path dir = Path.of(uploadDir);
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            return ResponseEntity.ok(Map.of("url", uploadBaseUrl + "/" + name));
        } catch (Exception e) {
            log.error("[Announcements] image upload failed: {}", e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Could not save the picture"));
        }
    }
}
