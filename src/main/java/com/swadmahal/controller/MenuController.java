package com.swadmahal.controller;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.model.MenuItem;
import com.swadmahal.repository.MenuConfigRepository;
import com.swadmahal.service.MenuService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Menu endpoints.
 *
 * Customer-facing (used by menu.html and future customer app):
 *   GET  /v1/menu/items                     → all active items with effective price
 *
 * Partner app (out-of-stock toggle):
 *   GET  /v1/menu/out-of-stock              → list of OOS item IDs
 *   POST /v1/menu/out-of-stock/{id}         → mark item out-of-stock
 *   DELETE /v1/menu/out-of-stock/{id}       → mark item in-stock
 *
 * Admin (price / discount management):
 *   GET  /v1/menu/config                    → current global discount %
 *   POST /v1/menu/config/global-discount    → set global discount % for all items
 *   PATCH /v1/menu/items/{id}               → update item base price / per-item discount / active flag
 */
@RestController
@RequestMapping("/menu")
@RequiredArgsConstructor
@Slf4j
public class MenuController {

    private final MenuService menuService;
    private final MenuConfigRepository menuConfigRepo;

    // ── Customer-facing ───────────────────────────────────────────────────────

    @GetMapping("/items")
    public ResponseEntity<List<Map<String, Object>>> getItems() {
        return ResponseEntity.ok(menuService.getMenuForCustomer());
    }

    // ── Partner app — OOS toggle ──────────────────────────────────────────────

    @GetMapping("/out-of-stock")
    public ResponseEntity<List<String>> getOutOfStock() {
        return ResponseEntity.ok(menuService.getOutOfStockIds());
    }

    @PostMapping("/out-of-stock/{id}")
    public ResponseEntity<Map<String, Object>> markOutOfStock(@PathVariable String id) {
        MenuItem m = menuService.setOutOfStock(id, true);
        return ResponseEntity.ok(Map.of("id", m.getId(), "outOfStock", true));
    }

    @DeleteMapping("/out-of-stock/{id}")
    public ResponseEntity<Map<String, Object>> markInStock(@PathVariable String id) {
        MenuItem m = menuService.setOutOfStock(id, false);
        return ResponseEntity.ok(Map.of("id", m.getId(), "outOfStock", false));
    }

    // ── Admin — global discount ───────────────────────────────────────────────

    @GetMapping("/config")
    public ResponseEntity<MenuConfig> getConfig() {
        return ResponseEntity.ok(menuService.getConfig());
    }

    @PostMapping("/config/global-discount")
    public ResponseEntity<MenuConfig> setGlobalDiscount(@RequestBody Map<String, Integer> body) {
        int pct = body.getOrDefault("percent", -1);
        if (pct < 0 || pct > 100) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(menuService.setGlobalDiscount(pct));
    }

    // ── Notification pause toggle ─────────────────────────────────────────────

    @PostMapping("/config/pause-notifications")
    public ResponseEntity<Map<String, Object>> pauseNotifications(@RequestBody Map<String, Integer> body) {
        int minutes = body.getOrDefault("minutes", 0);
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> { MenuConfig c = new MenuConfig(); return menuConfigRepo.save(c); });
        if (minutes <= 0) {
            cfg.setNotificationsPausedUntil(null);
        } else {
            cfg.setNotificationsPausedUntil(LocalDateTime.now().plusMinutes(minutes));
        }
        menuConfigRepo.save(cfg);
        boolean paused = cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil());
        return ResponseEntity.ok(Map.of("paused", paused, "pausedUntil", cfg.getNotificationsPausedUntil() != null ? cfg.getNotificationsPausedUntil().toString() : ""));
    }

    @GetMapping("/config/notification-status")
    public ResponseEntity<Map<String, Object>> getNotificationStatus() {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
        boolean paused = cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil());
        return ResponseEntity.ok(Map.of("paused", paused, "pausedUntil", cfg.getNotificationsPausedUntil() != null ? cfg.getNotificationsPausedUntil().toString() : ""));
    }

    // ── Partner app version check ─────────────────────────────────────────────

    /**
     * Returns the minimum required partner app version.
     * GET /v1/menu/config/app-version
     * Response: { "minPartnerVersion": "1.0.2" }
     */
    @GetMapping("/config/app-version")
    public ResponseEntity<Map<String, String>> getAppVersion() {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
        String apkUrl = cfg.getPartnerApkUrl() != null ? cfg.getPartnerApkUrl() : "";
        return ResponseEntity.ok(Map.of(
            "minPartnerVersion", cfg.getMinPartnerVersion(),
            "partnerApkUrl", apkUrl
        ));
    }

    /**
     * Update the minimum required partner app version and/or APK download URL.
     * PATCH /v1/menu/config/app-version
     * Body: { "minPartnerVersion": "1.0.2", "partnerApkUrl": "https://drive.google.com/..." }
     */
    @PatchMapping("/config/app-version")
    public ResponseEntity<Map<String, String>> setAppVersion(@RequestBody Map<String, String> body) {
        String version = body.get("minPartnerVersion");
        String apkUrl  = body.get("partnerApkUrl");
        if (version != null && !version.matches("\\d+\\.\\d+\\.\\d+")) {
            return ResponseEntity.badRequest().build();
        }
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> { MenuConfig c = new MenuConfig(); return menuConfigRepo.save(c); });
        if (version != null) cfg.setMinPartnerVersion(version);
        if (apkUrl  != null) cfg.setPartnerApkUrl(apkUrl);
        menuConfigRepo.save(cfg);
        log.info("[AppVersion] updated — version={}, apkUrl={}", cfg.getMinPartnerVersion(), cfg.getPartnerApkUrl());
        return ResponseEntity.ok(Map.of(
            "minPartnerVersion", cfg.getMinPartnerVersion(),
            "partnerApkUrl", cfg.getPartnerApkUrl() != null ? cfg.getPartnerApkUrl() : ""
        ));
    }

    // ── Admin — per-item update ───────────────────────────────────────────────

    @PatchMapping("/items/{id}")
    public ResponseEntity<MenuItem> updateItem(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        Integer basePrice            = body.containsKey("basePrice")
                ? ((Number) body.get("basePrice")).intValue() : null;
        Integer itemDiscountPercent  = body.containsKey("itemDiscountPercent")
                ? ((Number) body.get("itemDiscountPercent")).intValue() : null;
        Boolean active               = body.containsKey("active")
                ? (Boolean) body.get("active") : null;
        String nameBn                = body.containsKey("nameBn")
                ? (String) body.get("nameBn") : null;
        String image                 = body.containsKey("image")
                ? (String) body.get("image") : null;
        Integer prepTimeMinutes      = body.containsKey("prepTimeMinutes")
                ? ((Number) body.get("prepTimeMinutes")).intValue() : null;
        MenuItem updated = menuService.updateItem(id, basePrice, itemDiscountPercent, active, nameBn, image, prepTimeMinutes);
        return ResponseEntity.ok(updated);
    }
}
