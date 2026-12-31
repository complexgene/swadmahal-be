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
 *   GET  /v1/menu/items                     → all active items with effective price (no cost price)
 *
 * Partner app (cost price):
 *   GET  /v1/menu/items/partner             → all items including costPrice, for profit calculation
 *
 * Partner app (out-of-stock toggle):
 *   GET  /v1/menu/out-of-stock              → list of OOS item IDs
 *   POST /v1/menu/out-of-stock/{id}         → mark item out-of-stock
 *   DELETE /v1/menu/out-of-stock/{id}       → mark item in-stock
 *
 * Admin (price / discount management):
 *   GET  /v1/menu/config                    → current global discount %
 *   POST /v1/menu/config/global-discount    → set global discount % for all items
 *   PATCH /v1/menu/items/{id}               → update item base price / cost price / per-item discount / active flag
 */
@RestController
@RequestMapping("/menu")
@RequiredArgsConstructor
@Slf4j
public class MenuController {

    private final MenuService menuService;
    private final MenuConfigRepository menuConfigRepo;
    private final com.swadmahal.service.CustomerVersionService customerVersions;

    // ── Customer-facing ───────────────────────────────────────────────────────

    /**
     * GET /v1/menu/items?channel=online|dinein
     * Only the customer app gets the online menu; everything else (QR menu,
     * manage.html, partner app) is dine-in. Without a channel: browsers —
     * including cached copies of the old manage/menu pages — get dine-in, and
     * app requests (dart:io) get online, because customer-app builds before
     * 1.0.25 don't send a channel. Drop that fallback once they're gone.
     */
    @GetMapping("/items")
    public ResponseEntity<List<Map<String, Object>>> getItems(
            @RequestParam(required = false) String channel,
            @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        boolean online = channel != null
                ? "online".equalsIgnoreCase(channel)
                : userAgent != null && userAgent.contains("dart:io");
        return ResponseEntity.ok(menuService.getMenuForCustomer(online));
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

    /** Body: { "enabled": true } — online payment (Razorpay) on/off for customers. */
    @PostMapping("/config/online-payment")
    public ResponseEntity<MenuConfig> setOnlinePayment(@RequestBody Map<String, Object> body) {
        return ResponseEntity.ok(menuService.setOnlinePayment(Boolean.TRUE.equals(body.get("enabled"))));
    }

    /**
     * Customer support number (WhatsApp us / Help & Support in the customer app).
     * Body: { "phone": "9876543210" } — 10 digits, +91 / spaces / dashes are stripped.
     */
    @PostMapping("/config/support-phone")
    public ResponseEntity<?> setSupportPhone(@RequestBody Map<String, Object> body) {
        String raw = body.get("phone") == null ? "" : body.get("phone").toString();
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (!digits.matches("[6-9]\\d{9}")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Enter a 10-digit Indian mobile number"));
        }
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> menuConfigRepo.save(new MenuConfig()));
        cfg.setSupportPhone(digits);
        return ResponseEntity.ok(menuConfigRepo.save(cfg));
    }

    /**
     * Per-order charges on ONLINE orders. Body (both optional):
     * { "packagingChargePerOrder": 10, "platformFee": 5 }
     */
    @PostMapping("/config/fees")
    public ResponseEntity<?> setFees(@RequestBody Map<String, Object> body) {
        try {
            Integer packaging = body.get("packagingChargePerOrder") instanceof Number n ? n.intValue() : null;
            Integer platform = body.get("platformFee") instanceof Number n ? n.intValue() : null;
            return ResponseEntity.ok(menuService.setOrderFees(packaging, platform));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** Body: { "percent": 10, "channel": "online" | "dinein" } — channel defaults to dine-in. */
    @PostMapping("/config/global-discount")
    public ResponseEntity<MenuConfig> setGlobalDiscount(@RequestBody Map<String, Object> body) {
        int pct = body.get("percent") instanceof Number n ? n.intValue() : -1;
        if (pct < 0 || pct > 100) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(menuService.setGlobalDiscount(pct, "online".equalsIgnoreCase((String) body.get("channel"))));
    }

    /** Surge / price increase. Body: { "percent": 15, "channel": "online" | "dinein" } — channel defaults to dine-in. */
    @PostMapping("/config/global-markup")
    public ResponseEntity<MenuConfig> setGlobalMarkup(@RequestBody Map<String, Object> body) {
        int pct = body.get("percent") instanceof Number n ? n.intValue() : -1;
        if (pct < 0 || pct > 500) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(menuService.setGlobalMarkup(pct, "online".equalsIgnoreCase((String) body.get("channel"))));
    }

    // ── First-order discount (new mobile numbers, ONLINE orders only) ─────────

    @PostMapping("/config/first-order-discount")
    public ResponseEntity<MenuConfig> setFirstOrderDiscount(@RequestBody Map<String, Object> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        int pct = body.get("percent") != null ? ((Number) body.get("percent")).intValue() : -1;
        int cap = body.get("capRupees") != null ? ((Number) body.get("capRupees")).intValue() : -1;
        if (pct < 0 || pct > 100 || cap < 0) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(menuService.setFirstOrderDiscount(enabled, pct, cap));
    }

    // ── Scrolling announcement bar (customer app home screen) ─────────────────

    @PostMapping("/config/announcement")
    public ResponseEntity<MenuConfig> setAnnouncement(@RequestBody Map<String, Object> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        String text = (String) body.get("text");
        try {
            return ResponseEntity.ok(menuService.setAnnouncement(enabled, text));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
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

    // ── Customer app version check ────────────────────────────────────────────

    /**
     * Returns the minimum required customer app version.
     * GET /v1/menu/config/customer-app-version
     * Response: { "minCustomerVersion": "1.0.2", "customerApkUrl": "https://...",
     *             "minCustomerIosVersion": "1.0.26", "customerIosUpdateUrl": "https://apps.apple.com/..." }
     * The iOS pair is "" when not set; iPhones are only gated when both are set.
     *
     * minCustomerVersion / minCustomerIosVersion are what phones must run: the
     * minimum staff chose, but never above what that phone's store has (so a
     * forced update always has something to install). ?store=web|play says which
     * Android build is asking; older apps don't, and get the lower of the two.
     * chosenMinVersion / chosenMinIosVersion are what staff set; websiteVersion,
     * playStoreVersion and appStoreVersion are what each store has now.
     */
    /**
     * POST /v1/menu/config/payment-qr (multipart "file") — upload Swadmahal's
     * business UPI QR; riders show it at the door (GET /v1/menu/config → paymentQrUrl).
     * DELETE removes it.
     */
    @PostMapping("/config/payment-qr")
    public ResponseEntity<?> uploadPaymentQr(@RequestPart("file") org.springframework.web.multipart.MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 5L * 1024 * 1024) {
            return ResponseEntity.badRequest().body(Map.of("error", "Pick a picture under 5 MB"));
        }
        String n = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        String ext = type.contains("png") || n.endsWith(".png") ? ".png" : type.contains("webp") || n.endsWith(".webp") ? ".webp" : ".jpg";
        if (!(type.startsWith("image/") || n.matches(".*\\.(png|jpe?g|webp)$"))) {
            return ResponseEntity.badRequest().body(Map.of("error", "Use a JPG, PNG or WebP picture"));
        }
        try {
            java.nio.file.Path dir = java.nio.file.Path.of(paymentQrDir);
            java.nio.file.Files.createDirectories(dir);
            String name = "upi-qr-" + java.util.UUID.randomUUID().toString().substring(0, 8) + ext;
            java.nio.file.Files.copy(file.getInputStream(), dir.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            MenuConfig cfg = menuConfigRepo.findById(1).orElseThrow();
            cfg.setPaymentQrUrl(paymentQrBaseUrl + "/" + name);
            menuConfigRepo.save(cfg);
            log.info("[PaymentQr] uploaded {}", cfg.getPaymentQrUrl());
            return ResponseEntity.ok(Map.of("paymentQrUrl", cfg.getPaymentQrUrl()));
        } catch (Exception e) {
            log.error("[PaymentQr] upload failed: {}", e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Could not save the picture"));
        }
    }

    @DeleteMapping("/config/payment-qr")
    public ResponseEntity<?> deletePaymentQr() {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseThrow();
        cfg.setPaymentQrUrl(null);
        menuConfigRepo.save(cfg);
        return ResponseEntity.ok(Map.of("paymentQrUrl", ""));
    }

    @org.springframework.beans.factory.annotation.Value("${app.payment-qr.dir:/var/www/swadmahal-web/pay}")
    private String paymentQrDir;

    @org.springframework.beans.factory.annotation.Value("${app.payment-qr.base-url:https://sastabazaarcafe.in/pay}")
    private String paymentQrBaseUrl;

    @GetMapping("/config/customer-app-version")
    public ResponseEntity<Map<String, String>> getCustomerAppVersion(@RequestParam(required = false) String store) {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
        return ResponseEntity.ok(customerVersionBody(cfg, com.swadmahal.service.CustomerVersionService.parseAndroidStore(store)));
    }

    /**
     * Update the minimum required customer app version and/or update links.
     * PATCH /v1/menu/config/customer-app-version
     * Body (all optional): { "minCustomerVersion": "1.0.2", "customerApkUrl": "https://sastabazaarcafe.in/app/swadmahal.apk",
     *                        "minCustomerIosVersion": "1.0.26", "customerIosUpdateUrl": "https://apps.apple.com/..." }
     * An empty minCustomerIosVersion or customerIosUpdateUrl switches the iPhone gate off.
     * "minVersion": one minimum for every store ("" = force nobody). Each store
     * enforces it once it has that version — see getCustomerAppVersion.
     */
    @PatchMapping("/config/customer-app-version")
    public ResponseEntity<?> setCustomerAppVersion(@RequestBody Map<String, String> body) {
        String version = body.get("minCustomerVersion");
        String apkUrl  = body.get("customerApkUrl");
        String iosVersion = body.get("minCustomerIosVersion");
        String iosUrl = body.get("customerIosUpdateUrl");
        String all = body.get("minVersion");
        if (all != null) {
            if (!all.isEmpty() && !all.matches("\\d+\\.\\d+\\.\\d+")) return ResponseEntity.badRequest().build();
            version = all.isEmpty() ? "1.0.0" : all;
            iosVersion = all;
            if (iosUrl == null && !all.isEmpty()) iosUrl = APP_STORE_URL;
        }
        if (version != null && !version.matches("\\d+\\.\\d+\\.\\d+")) {
            return ResponseEntity.badRequest().build();
        }
        if (iosVersion != null && !iosVersion.isEmpty() && !iosVersion.matches("\\d+\\.\\d+\\.\\d+")) {
            return ResponseEntity.badRequest().build();
        }
        // A version a store doesn't have yet is fine: phones from that store are
        // only held to it once the store publishes it (see customerVersionBody).
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> { MenuConfig c = new MenuConfig(); return menuConfigRepo.save(c); });
        if (version != null) cfg.setMinCustomerVersion(version);
        if (apkUrl  != null) cfg.setCustomerApkUrl(apkUrl);
        if (iosVersion != null) cfg.setMinCustomerIosVersion(iosVersion.isEmpty() ? null : iosVersion);
        if (iosUrl != null) cfg.setCustomerIosUpdateUrl(iosUrl.isBlank() ? null : iosUrl.trim());
        if (cfg.getCustomerApkUrl() == null || cfg.getCustomerApkUrl().isBlank()) cfg.setCustomerApkUrl(WEBSITE_APK_URL);
        menuConfigRepo.save(cfg);
        log.info("[AppVersion] customer updated — version={}, apkUrl={}, ios={} ({})", cfg.getMinCustomerVersion(),
                cfg.getCustomerApkUrl(), cfg.getMinCustomerIosVersion(), cfg.getCustomerIosUpdateUrl());
        return ResponseEntity.ok(customerVersionBody(cfg, com.swadmahal.service.CustomerVersionService.Store.ANDROID_UNKNOWN));
    }

    private static final String APP_STORE_URL = "https://apps.apple.com/in/app/swadmahal/id6835446203";
    private static final String WEBSITE_APK_URL = "https://sastabazaarcafe.in/app/swadmahal.apk";

    private static volatile String storeCache;
    private static volatile long storeCacheAt;

    /** App Store version, remembered for 5 minutes (the customer app asks on every launch). */
    public static String cachedAppStoreVersion() {
        if (storeCache != null && System.currentTimeMillis() - storeCacheAt < 5 * 60_000L) return storeCache;
        String v = appStoreVersion();
        if (v != null) {
            storeCache = v;
            storeCacheAt = System.currentTimeMillis();
        }
        return v != null ? v : storeCache;
    }

    /** Version of the customer app live on the App Store (India), or null if Apple can't be reached. */
    static String appStoreVersion() {
        try {
            var client = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build();
            var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                    "https://itunes.apple.com/lookup?bundleId=com.sbzcafe.swadmahal&country=in&t=" + System.currentTimeMillis()))
                    .header("Cache-Control", "no-cache")
                    .timeout(java.time.Duration.ofSeconds(8)).build();
            String body = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString()).body();
            var m = java.util.regex.Pattern.compile("\"version\"\\s*:\\s*\"([0-9.]+)\"").matcher(body);
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** true if version [a] is older than [b] (major.minor.patch). */
    public static boolean isOlder(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int p = i < x.length ? Integer.parseInt(x[i]) : 0, q = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p < q;
        }
        return false;
    }

    private Map<String, String> customerVersionBody(MenuConfig cfg, com.swadmahal.service.CustomerVersionService.Store android) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("minCustomerVersion", customerVersions.effectiveMinimum(cfg, android));
        m.put("customerApkUrl", cfg.getCustomerApkUrl() != null ? cfg.getCustomerApkUrl() : "");
        m.put("minCustomerIosVersion", customerVersions.effectiveMinimum(cfg, com.swadmahal.service.CustomerVersionService.Store.IOS));
        m.put("customerIosUpdateUrl", cfg.getCustomerIosUpdateUrl() != null ? cfg.getCustomerIosUpdateUrl() : "");
        // For the partner app's Updates screen.
        m.put("chosenMinVersion", cfg.getMinCustomerVersion() != null ? cfg.getMinCustomerVersion() : "");
        m.put("chosenMinIosVersion", cfg.getMinCustomerIosVersion() != null ? cfg.getMinCustomerIosVersion() : "");
        m.put("websiteMinVersion", customerVersions.effectiveMinimum(cfg, com.swadmahal.service.CustomerVersionService.Store.WEB));
        m.put("playMinVersion", customerVersions.effectiveMinimum(cfg, com.swadmahal.service.CustomerVersionService.Store.PLAY));
        String web = customerVersions.websiteVersion(), play = customerVersions.playVersion(), apple = customerVersions.appStoreVersion();
        m.put("websiteVersion", web != null ? web : "");
        m.put("playStoreVersion", play != null ? play : "");
        m.put("appStoreVersion", apple != null ? apple : "");
        // Newest version the asking phone's store can install (for "new version available").
        String latest = customerVersions.latestFor(android);
        m.put("latestVersion", latest != null ? latest : "");
        m.put("latestIosVersion", apple != null ? apple : "");
        return m;
    }

    // ── Admin — add new item ──────────────────────────────────────────────────

    /**
     * POST /v1/menu/items
     * Body: { "name": "Tea", "category": "Beverages", "basePrice": 25,
     *          "nameBn": "চা" (optional), "isVeg": true (optional),
     *          "id", "image", "onlinePrice", "availableOnline", "availableDineIn" (all optional) }
     * basePrice is the dine-in price; onlinePrice defaults to the same.
     */
    @PostMapping("/items")
    public ResponseEntity<MenuItem> addItem(@RequestBody Map<String, Object> body) {
        String name = (String) body.get("name");
        String category = (String) body.get("category");
        Integer basePrice = body.get("basePrice") != null ? ((Number) body.get("basePrice")).intValue() : null;
        String nameBn = (String) body.get("nameBn");
        Boolean isVeg = (Boolean) body.get("isVeg");
        String id = body.get("id") != null ? body.get("id").toString() : null;
        String image = (String) body.get("image");
        Integer onlinePrice = body.get("onlinePrice") != null ? ((Number) body.get("onlinePrice")).intValue() : null;
        Boolean availableOnline = (Boolean) body.get("availableOnline");
        Boolean availableDineIn = (Boolean) body.get("availableDineIn");
        if (name == null || category == null || basePrice == null) {
            return ResponseEntity.badRequest().build();
        }
        try {
            MenuItem created = menuService.addItem(id, name, category, basePrice, nameBn, isVeg,
                    image, onlinePrice, availableOnline, availableDineIn);
            if (body.get("outlet") instanceof String outlet && !outlet.isBlank()) {
                created = menuService.setOutlet(created.getId(), outlet);
            }
            return ResponseEntity.ok(created);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    // ── Admin — per-item update ───────────────────────────────────────────────

    @PatchMapping("/items/{id}")
    public ResponseEntity<MenuItem> updateItem(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        String name                  = body.containsKey("name")
                ? (String) body.get("name") : null;
        Integer basePrice            = body.containsKey("basePrice")
                ? ((Number) body.get("basePrice")).intValue() : null;
        Integer costPrice            = body.containsKey("costPrice")
                ? ((Number) body.get("costPrice")).intValue() : null;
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
        Boolean isVeg                = body.containsKey("isVeg")
                ? (Boolean) body.get("isVeg") : null;
        MenuItem updated = menuService.updateItem(id, name, basePrice, costPrice, itemDiscountPercent, active, nameBn, image, prepTimeMinutes, isVeg);
        // Online-menu fields. "onlinePrice": null resets it to the dine-in price.
        if (body.containsKey("onlinePrice") || body.containsKey("availableOnline") || body.containsKey("availableDineIn")) {
            Object op = body.get("onlinePrice");
            updated = menuService.updateChannels(id,
                    op != null ? ((Number) op).intValue() : null,
                    body.containsKey("onlinePrice") && op == null,
                    (Boolean) body.get("availableOnline"),
                    (Boolean) body.get("availableDineIn"));
        }
        if (body.get("packingCharge") instanceof Number pc) {
            updated = menuService.updatePackingCharge(id, pc.intValue());
        }
        if (body.get("outlet") instanceof String outlet && !outlet.isBlank()) {
            try {
                updated = menuService.setOutlet(id, outlet);
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().build();
            }
        }
        return ResponseEntity.ok(updated);
    }

    // ── Partner app — items with cost price ───────────────────────────────────
    // Separate from GET /items (customer-facing) since cost price must never
    // be exposed to the public menu endpoint.

    @GetMapping("/items/partner")
    public ResponseEntity<List<Map<String, Object>>> getItemsForPartner() {
        return ResponseEntity.ok(menuService.getMenuForPartner());
    }
}
