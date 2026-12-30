package com.swadmahal.service;

import com.swadmahal.controller.MenuController;
import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Which customer-app version each store has, and the minimum each kind of
 * phone must run.
 *
 * <p>Staff pick one minimum ("everyone on at least 1.0.47"). Each store only
 * enforces it once that store actually has the version, so nobody is sent to
 * an update screen with nothing to install:
 * <ul>
 *   <li>website APK — the version in whats-new.json (published with the APK)</li>
 *   <li>Google Play — read from the public listing</li>
 *   <li>App Store — Apple's lookup API</li>
 * </ul>
 * Apps up to 1.0.47 don't say which store they came from, so an Android phone
 * that doesn't say is capped by both the website and Play versions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerVersionService {

    public enum Store { WEB, PLAY, IOS, ANDROID_UNKNOWN }

    private static final String PLAY_URL =
            "https://play.google.com/store/apps/details?id=com.sbzcafe.swadmahal&hl=en_IN&gl=IN";
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+\\.\\d+");
    // Play pages carry the version as [[["1.0.46"]], — under key "141" today.
    private static final Pattern PLAY_KEYED = Pattern.compile("\"141\":\\[\\[\\[\"(\\d+\\.\\d+\\.\\d+)\"\\]\\]");
    private static final Pattern PLAY_ANY = Pattern.compile("\\[\\[\\[\"(\\d+\\.\\d+\\.\\d+)\"\\]\\]");
    private static final Pattern NOTES_VERSION = Pattern.compile("\"version\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+)\"");
    private static final long PLAY_TTL_MS = 15 * 60_000L;

    private final MenuConfigRepository menuConfigRepo;

    @Value("${app.whats-new-path:/var/www/swadmahal-web/whats-new.json}")
    private String whatsNewPath;

    private volatile String playCache;
    private volatile long playCacheAt;

    // ── Store versions ─────────────────────────────────────────────────────

    /** Version on the website (the release the What's-new notes describe), or null. */
    public String websiteVersion() {
        try {
            String json = Files.readString(Path.of(whatsNewPath), StandardCharsets.UTF_8);
            var m = NOTES_VERSION.matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Version live on the App Store (cached 5 min), or null. */
    public String appStoreVersion() {
        return MenuController.cachedAppStoreVersion();
    }

    /**
     * Version live on Google Play (cached 15 min). If Play can't be read, the
     * last version seen (saved in menu_config) is used; null if never seen.
     */
    public String playVersion() {
        if (playCache != null && System.currentTimeMillis() - playCacheAt < PLAY_TTL_MS) return playCache;
        String v = fetchPlayVersion();
        MenuConfig cfg = menuConfigRepo.findById(1).orElse(null);
        if (v != null) {
            playCache = v;
            playCacheAt = System.currentTimeMillis();
            if (cfg != null && !v.equals(cfg.getPlayStoreVersion())) {
                log.info("[AppVersion] Google Play now has {} (was {})", v, cfg.getPlayStoreVersion());
                cfg.setPlayStoreVersion(v);
                menuConfigRepo.save(cfg);
            }
            return v;
        }
        return cfg != null ? cfg.getPlayStoreVersion() : playCache;
    }

    private String fetchPlayVersion() {
        try {
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL).build();
            var req = HttpRequest.newBuilder(URI.create(PLAY_URL))
                    .header("User-Agent", "Mozilla/5.0")
                    .header("Accept-Language", "en-IN")
                    .timeout(Duration.ofSeconds(10)).build();
            var res = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return null;
            var m = PLAY_KEYED.matcher(res.body());
            if (m.find()) return m.group(1);
            m = PLAY_ANY.matcher(res.body());
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ── Minimums ───────────────────────────────────────────────────────────

    /**
     * The minimum this phone must run: the chosen minimum, but never above
     * what its store has. "" = no minimum (iPhone gate off).
     */
    public String effectiveMinimum(MenuConfig cfg, Store store) {
        if (store == Store.IOS) {
            String want = cfg.getMinCustomerIosVersion();
            if (blank(want) || blank(cfg.getCustomerIosUpdateUrl())) return "";
            String v = capAt(want, appStoreVersion());
            return v == null ? "" : v;
        }
        String want = cfg.getMinCustomerVersion();
        if (blank(want)) return "1.0.0";
        String v = capAt(want, websiteVersion());
        if (v != null && (store == Store.PLAY || store == Store.ANDROID_UNKNOWN)) v = capAt(v, playVersion());
        return v == null ? "1.0.0" : v;
    }

    /**
     * [want], lowered to [have] when the store has an older version.
     * null when the store's version is unknown — then nothing is forced,
     * since we can't tell whether the update can be installed.
     */
    private static String capAt(String want, String have) {
        if (have == null || !VERSION.matcher(have).matches()) return null;
        return MenuController.isOlder(have, want) ? have : want;
    }

    /** Store the Android app says it came from (?store=web|play); apps up to 1.0.47 don't say. */
    public static Store parseAndroidStore(String s) {
        if (s == null || s.isBlank()) return Store.ANDROID_UNKNOWN;
        return switch (s.trim().toLowerCase()) {
            case "play", "playstore" -> Store.PLAY;
            case "web", "website", "sideload" -> Store.WEB;
            default -> Store.ANDROID_UNKNOWN;
        };
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
