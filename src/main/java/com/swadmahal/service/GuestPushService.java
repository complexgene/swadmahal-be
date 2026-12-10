package com.swadmahal.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.*;
import com.swadmahal.repository.GuestPushDeviceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Push to app installs that haven't logged in (guest_push_devices), for
 * Reach broadcasts. Uses the customer Firebase app FcmService initialises.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuestPushService {

    private final JdbcTemplate jdbc;
    private final GuestPushDeviceRepository guestRepo;

    /** Guest tokens not already registered to a logged-in customer. */
    public List<String> guestTokens() {
        return jdbc.queryForList("""
                SELECT g.fcm_token FROM guest_push_devices g
                WHERE g.fcm_token NOT IN (SELECT fcm_token FROM customer_fcm_tokens)""", String.class);
    }

    /** Returns {sent, failed}. Stale tokens are deleted. */
    public int[] send(String title, String body) {
        List<String> tokens = guestTokens();
        if (tokens.isEmpty()) return new int[]{0, 0};
        FirebaseApp app;
        try {
            app = FirebaseApp.getInstance("customer");
        } catch (IllegalStateException e) {
            log.warn("[GuestPush] Customer Firebase app not initialised — skipping");
            return new int[]{0, tokens.size()};
        }
        FirebaseMessaging messaging = FirebaseMessaging.getInstance(app);
        int sent = 0;
        List<String> stale = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i += 500) {
            List<String> chunk = tokens.subList(i, Math.min(i + 500, tokens.size()));
            MulticastMessage message = MulticastMessage.builder()
                    .addAllTokens(chunk)
                    .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                    .setAndroidConfig(AndroidConfig.builder()
                            .setPriority(AndroidConfig.Priority.HIGH)
                            .setNotification(AndroidNotification.builder()
                                    .setChannelId("promotions").setSound("default").build())
                            .build())
                    .setApnsConfig(ApnsConfig.builder().setAps(Aps.builder().setSound("default").build()).build())
                    .build();
            try {
                BatchResponse response = messaging.sendEachForMulticast(message);
                sent += response.getSuccessCount();
                List<SendResponse> responses = response.getResponses();
                for (int j = 0; j < responses.size(); j++) {
                    if (responses.get(j).isSuccessful()) continue;
                    FirebaseMessagingException ex = responses.get(j).getException();
                    MessagingErrorCode code = ex != null ? ex.getMessagingErrorCode() : null;
                    log.warn("[GuestPush] failed: {} ({})", code, ex != null ? ex.getMessage() : "unknown");
                    if (code == MessagingErrorCode.UNREGISTERED || code == MessagingErrorCode.INVALID_ARGUMENT) {
                        stale.add(chunk.get(j));
                    }
                }
            } catch (Exception e) {
                log.error("[GuestPush] chunk failed: {}", e.getMessage());
            }
        }
        if (!stale.isEmpty()) guestRepo.deleteByFcmTokenIn(stale);
        log.info("[GuestPush] \"{}\" → sent {}/{} guest devices", title, sent, tokens.size());
        return new int[]{sent, tokens.size() - sent};
    }
}
