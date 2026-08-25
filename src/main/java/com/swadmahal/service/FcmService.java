package com.swadmahal.service;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class FcmService {

    private final MenuConfigRepository menuConfigRepo;

    // In-memory set — loaded from DB on startup, updated on each registration
    private final Set<String> partnerTokens = Collections.newSetFromMap(new ConcurrentHashMap<>());

    @PostConstruct
    public void init() {
        try {
            if (FirebaseApp.getApps().isEmpty()) {
                InputStream serviceAccount = getClass()
                        .getClassLoader()
                        .getResourceAsStream("firebase-service-account.json");
                if (serviceAccount == null) {
                    log.warn("[FCM] firebase-service-account.json not found — push notifications disabled");
                    return;
                }
                FirebaseOptions options = FirebaseOptions.builder()
                        .setCredentials(GoogleCredentials.fromStream(serviceAccount)
                                .createScoped("https://www.googleapis.com/auth/firebase.messaging"))
                        .build();
                FirebaseApp.initializeApp(options);
                log.info("[FCM] Firebase initialized");
            }
        } catch (Exception e) {
            log.error("[FCM] Failed to initialize Firebase: {}", e.getMessage());
        }

        // Load persisted token from DB so notifications survive backend restarts
        menuConfigRepo.findById(1).ifPresent(cfg -> {
            if (cfg.getPartnerFcmToken() != null && !cfg.getPartnerFcmToken().isBlank()) {
                partnerTokens.add(cfg.getPartnerFcmToken());
                log.info("[FCM] Loaded persisted partner token from DB");
            }
        });
    }

    public void registerToken(String token) {
        partnerTokens.add(token);
        log.info("[FCM] Partner token registered (total: {})", partnerTokens.size());
        // Persist so it survives backend restarts
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> {
            MenuConfig c = new MenuConfig(); menuConfigRepo.save(c); return c;
        });
        cfg.setPartnerFcmToken(token);
        menuConfigRepo.save(cfg);
        log.info("[FCM] Partner token persisted to DB");
    }

    public void removeToken(String token) {
        partnerTokens.remove(token);
    }

    public void sendToPartner(String title, String body) {
        boolean muted = menuConfigRepo.findById(1)
            .map(cfg -> cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil()))
            .orElse(false);
        log.info("[FCM] Sending alert (muted={})", muted);
        sendDataToAll("alert", title, body, muted);
    }

    /** Sends a SILENCE command to all partner devices — stops the alert sound on every device. */
    public void silenceAll() {
        sendDataToAll("silence", null, null);
    }

    private void sendDataToAll(String type, String title, String body) {
        sendDataToAll(type, title, body, false);
    }

    private void sendDataToAll(String type, String title, String body, boolean muted) {
        if (partnerTokens.isEmpty()) {
            log.warn("[FCM] No partner tokens registered — skipping push type={}", type);
            return;
        }
        if (FirebaseApp.getApps().isEmpty()) {
            log.warn("[FCM] Firebase not initialized — skipping push type={}", type);
            return;
        }
        for (String token : partnerTokens) {
            try {
                // Data-only message — no notification block.
                // A notification block causes Android's FCM SDK to handle delivery
                // itself when the app is backgrounded, bypassing onMessageReceived()
                // entirely and playing no sound. Data-only always triggers
                // AlertMessagingService.onMessageReceived() regardless of app state.
                Message.Builder builder = Message.builder()
                        .setToken(token)
                        .setAndroidConfig(AndroidConfig.builder()
                                .setPriority(AndroidConfig.Priority.HIGH)
                                .build())
                        .putData("type", type);
                if (title != null) builder.putData("title", title);
                if (body  != null) builder.putData("body",  body);
                builder.putData("muted", muted ? "true" : "false");
                String response = FirebaseMessaging.getInstance().send(builder.build());
                log.info("[FCM] Sent type={} → {} ({})", type, token.substring(0, 10) + "...", response);
            } catch (Exception e) {
                log.error("[FCM] Failed to send type={} to token {}: {}", type,
                        token.substring(0, 10) + "...", e.getMessage());
            }
        }
    }
}
