package com.swadmahal.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/**
 * Morning "go online and earn" reminder to every approved rider, in Bengali
 * and English, half an hour before the restaurant opens. Skipped on days the
 * restaurant is switched to closed. Riders' push tokens come from the rider
 * app (rider app 1.7+, riders.fcm_token — same database), sent through the
 * same Firebase project as the customer app.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiderNudgeService {

    static final String TITLE = "শুভ সকাল! আজ অনলাইন হন 🛵 · Go online today";
    static final String BODY = "অর্ডার আসছে — এখনই অনলাইন হন, বেশি ডেলিভারি মানে বেশি আয়।\n"
            + "Orders are coming in. Go online now: more deliveries, more earnings!";
    static final int MINUTES_BEFORE_OPENING = 30;

    private final JdbcTemplate jdbc;
    private final OutletService outlet;

    @PostConstruct
    void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS rider_nudge_days (day DATE PRIMARY KEY, sent INT, failed INT)");
    }

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Kolkata")
    public void tick() {
        var cfg = outlet.config();
        if ("CLOSED".equals(cfg.getOutletMode())) return; // closed today: no nudge
        LocalTime now = LocalTime.now(FunnelService.IST).withSecond(0).withNano(0);
        LocalTime open;
        try {
            open = LocalTime.parse(cfg.getOutletOpenTime());
        } catch (Exception e) {
            open = LocalTime.of(11, 0);
        }
        LocalTime at = open.minusMinutes(MINUTES_BEFORE_OPENING);
        if (now.isBefore(at) || now.isAfter(at.plusMinutes(20))) return;
        LocalDate today = LocalDate.now(FunnelService.IST);
        if (jdbc.update("INSERT IGNORE INTO rider_nudge_days (day, sent, failed) VALUES (?, 0, 0)", today) == 0) return;
        int[] r = send(TITLE, BODY);
        jdbc.update("UPDATE rider_nudge_days SET sent = ?, failed = ? WHERE day = ?", r[0], r[1], today);
        log.info("[RiderNudge] morning reminder sent to {} riders ({} failed)", r[0], r[1]);
    }

    /** Push [title]/[body] to every approved rider with the app. Returns {sent, failed}. */
    public int[] send(String title, String body) {
        List<String> tokens = jdbc.queryForList(
                "SELECT fcm_token FROM riders WHERE fcm_token IS NOT NULL AND fcm_token <> '' "
                        + "AND verification_status = 'APPROVED' AND phone <> '9999999999'", String.class);
        if (tokens.isEmpty()) return new int[]{0, 0};
        FirebaseApp app;
        try {
            app = FirebaseApp.getInstance("customer");
        } catch (IllegalStateException e) {
            log.warn("[RiderNudge] Firebase not initialised — skipping");
            return new int[]{0, tokens.size()};
        }
        MulticastMessage msg = MulticastMessage.builder()
                .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH).build())
                .putData("type", "RIDER_GO_ONLINE")
                .addAllTokens(tokens)
                .build();
        try {
            BatchResponse res = FirebaseMessaging.getInstance(app).sendEachForMulticast(msg);
            for (int i = 0; i < res.getResponses().size(); i++) {
                SendResponse sr = res.getResponses().get(i);
                if (!sr.isSuccessful() && sr.getException() != null
                        && sr.getException().getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                    jdbc.update("UPDATE riders SET fcm_token = NULL WHERE fcm_token = ?", tokens.get(i));
                }
            }
            return new int[]{res.getSuccessCount(), res.getFailureCount()};
        } catch (Exception e) {
            log.warn("[RiderNudge] send failed: {}", e.getMessage());
            return new int[]{0, tokens.size()};
        }
    }
}
