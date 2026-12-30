package com.swadmahal.service;

import com.swadmahal.controller.MenuController;
import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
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
    // The release actually on the website. "version" (what apps up to 1.0.48
    // offer as "new version available") is kept at or below Google Play's.
    private static final Pattern NOTES_WEBSITE = Pattern.compile("\"websiteVersion\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+)\"");
    private static final long PLAY_TTL_MS = 15 * 60_000L;

    private final MenuConfigRepository menuConfigRepo;

    @Value("${app.whats-new-path:/var/www/swadmahal-web/whats-new.json}")
    private String whatsNewPath;

    /** Off on the demo server, which shares the jar but must not touch the live notes. */
    @Value("${app.notes-sync.enabled:true}")
    private boolean notesSyncEnabled;

    private volatile String playCache;
    private volatile long playCacheAt;

    // ── Store versions ─────────────────────────────────────────────────────

    /** Version on the website (the release the What's-new notes describe), or null. */
    public String websiteVersion() {
        try {
            String json = Files.readString(Path.of(whatsNewPath), StandardCharsets.UTF_8);
            var w = NOTES_WEBSITE.matcher(json);
            if (w.find()) return w.group(1);
            var m = NOTES_VERSION.matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Newest version this phone's store can install — what the app offers as
     * "new version available". Website: the website release; Play / App Store:
     * what they have published; an Android app that doesn't say: the lower of
     * website and Play. null if unknown.
     */
    public String latestFor(Store store) {
        return switch (store) {
            case IOS -> appStoreVersion();
            case WEB -> websiteVersion();
            case PLAY -> playVersion();
            case ANDROID_UNKNOWN -> lower(websiteVersion(), playVersion());
        };
    }

    /**
     * Apps up to 1.0.48 take "new version available" from whats-new.json's
     * "version" and, from Play, open Google Play — which had nothing to install
     * when the website was ahead. Every 15 min this keeps "version" at the lower
     * of the website release and Play, and "websiteVersion" at the website
     * release, so it rises by itself as soon as Play publishes.
     */
    @Scheduled(fixedDelay = 15 * 60_000L, initialDelay = 60_000L)
    public void syncNotesVersion() {
        if (!notesSyncEnabled) return;
        try {
            Path path = Path.of(whatsNewPath);
            String json = Files.readString(path, StandardCharsets.UTF_8);
            String web = websiteVersion();
            if (web == null) return;
            String target = lower(web, playVersion());
            var m = NOTES_VERSION.matcher(json);
            if (!m.find()) return;
            String out = json;
            if (!NOTES_WEBSITE.matcher(json).find()) {
                out = out.substring(0, m.end()) + ",\n  \"websiteVersion\": \"" + web + "\"" + out.substring(m.end());
            }
            if (!target.equals(m.group(1))) {
                out = out.substring(0, m.start(1)) + target + out.substring(m.end(1));
            }
            if (!out.equals(json)) {
                Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
                Files.writeString(tmp, out, StandardCharsets.UTF_8);
                Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                log.info("[AppVersion] release notes now offer {} (website {}, Play {})", target, web, playVersion());
            }
        } catch (Exception e) {
            log.warn("[AppVersion] could not update release notes version: {}", e.getMessage());
        }
    }

    /** The older of two versions; the other one when either is unknown. */
    static String lower(String a, String b) {
        boolean va = a != null && VERSION.matcher(a).matches(), vb = b != null && VERSION.matcher(b).matches();
        if (!va) return vb ? b : null;
        if (!vb) return a;
        return MenuController.isOlder(b, a) ? b : a;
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
