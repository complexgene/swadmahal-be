package com.swadmahal.service;

import com.google.firebase.messaging.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Push "a setting was changed" alerts to every partner-app device — always
 * on, no switch. Push only, fire-and-forget.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OwnerAlertService {

    private final JdbcTemplate jdbc;

    public void alert(String title, String body) {
        CompletableFuture.runAsync(() -> send(title, body));
    }

    private void send(String title, String body) {
        try {
            List<String> tokens = jdbc.queryForList(
                    "SELECT fcm_token FROM partner_fcm_tokens", String.class);
            if (tokens.isEmpty()) {
                log.info("[OwnerAlert] no partner devices registered ({})", body);
                return;
            }
            int sent = 0;
            for (String token : tokens) {
                try {
                    // Same shape as the partner app's other pushes: data-only for
                    // Android (its alert service shows it — "reminder" = one chime,
                    // not the order alarm), plus a visible APNs alert for iPhone.
                    FirebaseMessaging.getInstance().send(Message.builder()
                            .setToken(token)
                            .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH).build())
                            .putData("type", "reminder")
                            .putData("title", title)
                            .putData("body", body)
                            .putData("muted", "false")
                            .setApnsConfig(ApnsConfig.builder()
                                    .putHeader("apns-priority", "10")
                                    .setAps(Aps.builder()
                                            .setAlert(ApsAlert.builder().setTitle(title).setBody(body).build())
                                            .setSound("default").build())
                                    .build())
                            .build());
                    sent++;
                } catch (Exception e) {
                    log.warn("[OwnerAlert] send to {}... failed: {}", token.substring(0, Math.min(10, token.length())), e.getMessage());
                }
            }
            log.info("[OwnerAlert] \"{}\" → {}/{} partner devices", body, sent, tokens.size());
        } catch (Exception e) {
            log.warn("[OwnerAlert] failed: {}", e.getMessage());
        }
    }
}
