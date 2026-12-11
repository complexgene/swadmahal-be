package com.swadmahal.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Push alerts to the owner's phone(s) through the customer app (the owner
 * logs in there with their own number). Used for "a setting was changed"
 * alerts. Push only — never falls back to SMS. Fire-and-forget.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OwnerAlertService {

    private final JdbcTemplate jdbc;

    @Value("${owner.alert-phones:9620332800}")
    private String ownerPhones;

    public void alert(String title, String body) {
        CompletableFuture.runAsync(() -> send(title, body));
    }

    private void send(String title, String body) {
        try {
            List<String> phones = Arrays.stream(ownerPhones.split(",")).map(String::trim).filter(p -> !p.isEmpty()).toList();
            if (phones.isEmpty()) return;
            String in = String.join(",", phones.stream().map(p -> "?").toList());
            List<String> tokens = jdbc.queryForList(
                    "SELECT fcm_token FROM customer_fcm_tokens WHERE mobile_number IN (" + in + ")", String.class, phones.toArray());
            if (tokens.isEmpty()) {
                log.info("[OwnerAlert] no device for {} — log in to the customer app with that number. ({})", phones, body);
                return;
            }
            FirebaseMessaging messaging = FirebaseMessaging.getInstance(FirebaseApp.getInstance("customer"));
            BatchResponse r = messaging.sendEachForMulticast(MulticastMessage.builder()
                    .addAllTokens(tokens)
                    .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                    .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH)
                            .setNotification(AndroidNotification.builder().setChannelId("promotions").setSound("default").build())
                            .build())
                    .setApnsConfig(ApnsConfig.builder().setAps(Aps.builder().setSound("default").build()).build())
                    .build());
            log.info("[OwnerAlert] \"{}\" → {}/{} devices", body, r.getSuccessCount(), tokens.size());
        } catch (Exception e) {
            log.warn("[OwnerAlert] failed: {}", e.getMessage());
        }
    }
}
