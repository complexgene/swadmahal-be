package com.swadmahal.service;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.Aps;
import com.google.firebase.messaging.ApsAlert;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import com.swadmahal.model.CustomerFcmToken;
import com.swadmahal.model.MenuConfig;
import com.swadmahal.model.PartnerFcmToken;
import com.swadmahal.repository.CustomerFcmTokenRepository;
import com.swadmahal.repository.MenuConfigRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PartnerFcmTokenRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class FcmService {

    private final MenuConfigRepository menuConfigRepo;
    private final CustomerFcmTokenRepository customerTokenRepo;
    private final PartnerFcmTokenRepository partnerTokenRepo;
    private final OrderRepository orderRepo;
    private final SmsService smsService;

    // In-memory set — loaded from DB on startup, updated on each registration
    private final Set<String> partnerTokens = Collections.newSetFromMap(new ConcurrentHashMap<>());

    // The customer app lives in a different Firebase project (artrbilling24x7)
    // from the partner app (sbcafe-8660c). FCM only accepts a token from
    // credentials of the project that issued it, so customer pushes need
    // their own FirebaseApp — sending them via the default (partner) app
    // fails every token with SENDER_ID_MISMATCH.
    private static final String CUSTOMER_APP_NAME = "customer";
    private static final String CUSTOMER_SERVICE_ACCOUNT = "firebase-customer-service-account.json";
    private FirebaseApp customerApp;

    // Fallback when there's no customer key file: send to this project using
    // the default (partner) service account, which must be granted
    // "Firebase Cloud Messaging API Admin" on it.
    @org.springframework.beans.factory.annotation.Value("${fcm.customer.project-id:}")
    private String customerProjectId;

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
        initCustomerApp();

        // Load every persisted partner token (one per device — owner's phone,
        // kitchen tablet, etc.) so notifications reach all of them even after
        // a backend restart, not just whichever registered most recently.
        List<PartnerFcmToken> persisted = partnerTokenRepo.findAll();
        persisted.forEach(t -> partnerTokens.add(t.getFcmToken()));
        if (!persisted.isEmpty()) {
            log.info("[FCM] Loaded {} persisted partner token(s) from DB", persisted.size());
        }
    }

    private void initCustomerApp() {
        String keyFile = CUSTOMER_SERVICE_ACCOUNT;
        if (getClass().getClassLoader().getResource(CUSTOMER_SERVICE_ACCOUNT) == null) {
            if (customerProjectId == null || customerProjectId.isBlank()) {
                log.warn("[FCM] {} not found and fcm.customer.project-id unset — customer push notifications disabled",
                        CUSTOMER_SERVICE_ACCOUNT);
                return;
            }
            keyFile = "firebase-service-account.json";
        }
        try (InputStream serviceAccount = getClass().getClassLoader().getResourceAsStream(keyFile)) {
            if (serviceAccount == null) {
                log.warn("[FCM] {} not found — customer push notifications disabled", keyFile);
                return;
            }
            FirebaseOptions.Builder options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.fromStream(serviceAccount)
                            .createScoped("https://www.googleapis.com/auth/firebase.messaging"));
            if (customerProjectId != null && !customerProjectId.isBlank()) {
                options.setProjectId(customerProjectId);
            }
            customerApp = FirebaseApp.initializeApp(options.build(), CUSTOMER_APP_NAME);
            log.info("[FCM] Customer Firebase app initialized (project: {}, key: {})",
                    customerApp.getOptions().getProjectId(), keyFile);
        } catch (Exception e) {
            log.error("[FCM] Failed to initialize customer Firebase app: {}", e.getMessage());
        }
    }

    public void registerToken(String token) {
        partnerTokens.add(token);
        log.info("[FCM] Partner token registered (total: {})", partnerTokens.size());
        // Persist so it survives backend restarts — one row per device.
        if (partnerTokenRepo.findByFcmToken(token).isEmpty()) {
            PartnerFcmToken row = new PartnerFcmToken();
            row.setFcmToken(token);
            partnerTokenRepo.save(row);
            log.info("[FCM] Partner token persisted to DB");
        }
    }

    public void removeToken(String token) {
        partnerTokens.remove(token);
        partnerTokenRepo.deleteByFcmToken(token);
    }

    public void sendToPartner(String title, String body) {
        boolean muted = menuConfigRepo.findById(1)
            .map(cfg -> cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil()))
            .orElse(false);
        log.info("[FCM] Sending alert (muted={})", muted);
        sendDataToAll("alert", title, body, muted);
    }

    /**
     * Same channel as {@link #sendToPartner}, but a brief single ring instead
     * of the looping alarm — for reminders that recur on their own schedule
     * (e.g. the prep-checklist nag every 30 min) where a 10-minute loop each
     * time would be far more disruptive than useful.
     */
    public void sendReminderToPartner(String title, String body) {
        boolean muted = menuConfigRepo.findById(1)
            .map(cfg -> cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil()))
            .orElse(false);
        log.info("[FCM] Sending reminder (muted={})", muted);
        sendDataToAll("reminder", title, body, muted);
    }

    /**
     * Morning P&L summary: a single chime like a reminder, and tapping it opens
     * Analytics → Profit/Loss in the partner app.
     */
    public void sendSummaryToPartner(String title, String body) {
        boolean muted = menuConfigRepo.findById(1)
            .map(cfg -> cfg.getNotificationsPausedUntil() != null && LocalDateTime.now().isBefore(cfg.getNotificationsPausedUntil()))
            .orElse(false);
        log.info("[FCM] Sending P&L summary (muted={})", muted);
        sendDataToAll("summary", title, body, muted);
    }

    /** Sends a SILENCE command to all partner devices — stops the alert sound on every device. */
    public void silenceAll() {
        sendDataToAll("silence", null, null);
    }

    /**
     * Broadcasts a promo/announcement to customers, picking the channel per
     * recipient: push notification if they have the app (registered FCM
     * token), SMS fallback otherwise — so a promo like "50% off today" can
     * reach dine-in-only customers who've never installed the app, not just
     * app users. SMS actually sends only if Twilio is enabled/configured;
     * otherwise it's counted as attempted-but-not-delivered.
     *
     * @param includeSmsFallback if false, only customers with an FCM token
     *                           are targeted (app-only scope) — no SMS at all.
     */
    public Map<String, Object> broadcast(String title, String body, boolean includeSmsFallback) {
        Map<String, Object> result = new HashMap<>();

        List<CustomerFcmToken> tokenEntries = customerTokenRepo.findAll();
        Set<String> mobilesWithToken = new HashSet<>();
        List<String> tokens = new ArrayList<>();
        for (CustomerFcmToken t : tokenEntries) {
            mobilesWithToken.add(t.getMobileNumber());
            tokens.add(t.getFcmToken());
        }

        int pushSent = sendPushToTokens(title, body, tokens);
        result.put("pushSentTo", pushSent);
        result.put("pushTargeted", tokens.size());
        if (customerApp == null) {
            result.put("pushError", "Customer push not configured on server (" + CUSTOMER_SERVICE_ACCOUNT + " missing)");
        }

        if (!includeSmsFallback) {
            result.put("smsSentTo", 0);
            result.put("smsSkipped", 0);
            return result;
        }

        // Every ordering customer (ONLINE + DINE_IN) who does NOT have an FCM
        // token gets SMS instead.
        List<String> allCustomerMobiles = orderRepo.findAllDistinctCustomerMobileNumbers();
        int smsSent = 0;
        int smsSkipped = 0;
        String smsMessage = title + " - " + body;
        for (String mobile : allCustomerMobiles) {
            if (mobilesWithToken.contains(mobile)) continue; // already reached via push
            boolean delivered = smsService.sendSms(mobile, smsMessage);
            if (delivered) smsSent++; else smsSkipped++;
        }
        result.put("smsSentTo", smsSent);
        result.put("smsSkipped", smsSkipped);
        log.info("[FCM] Broadcast complete — push: {}, sms sent: {}, sms skipped (Twilio off/failed): {}",
                pushSent, smsSent, smsSkipped);
        return result;
    }

    /**
     * Notifies one customer (by mobile number) — push if they have the app
     * registered, SMS otherwise (SMS only actually sends if Twilio is on).
     * Best-effort: never throws.
     *
     * @return true if the push or SMS was accepted for delivery
     */
    /** Push only (no SMS fallback) to one customer's registered device; true if accepted. */
    /** Push-only to one customer with tracking data (no SMS fallback). */
    public boolean pushToCustomer(String mobileNumber, String title, String body, Map<String, String> data) {
        if (mobileNumber == null || mobileNumber.isBlank()) return false;
        return customerTokenRepo.findByMobileNumber(mobileNumber)
                .map(t -> sendPushToTokens(title, body, List.of(t.getFcmToken()), data) > 0)
                .orElse(false);
    }

    public boolean pushToCustomer(String mobileNumber, String title, String body) {
        if (mobileNumber == null || mobileNumber.isBlank()) return false;
        return customerTokenRepo.findByMobileNumber(mobileNumber)
                .map(t -> sendPushToTokens(title, body, List.of(t.getFcmToken())) > 0)
                .orElse(false);
    }

    public boolean notifyCustomer(String mobileNumber, String title, String body) {
        if (mobileNumber == null || mobileNumber.isBlank()) return false;
        String token = customerTokenRepo.findByMobileNumber(mobileNumber)
                .map(CustomerFcmToken::getFcmToken)
                .orElse(null);
        if (token != null && sendPushToTokens(title, body, List.of(token)) > 0) {
            return true;
        }
        return smsService.sendSms(mobileNumber, title + " - " + body);
    }

    /**
     * Push-only test to a single customer — lets the partner app check that
     * broadcasts arrive without sending to everyone. No SMS fallback.
     */
    public Map<String, Object> testPush(String mobileNumber, String title, String body) {
        Map<String, Object> result = new HashMap<>();
        result.put("registeredDevices", customerTokenRepo.count());
        String token = customerTokenRepo.findByMobileNumber(mobileNumber)
                .map(CustomerFcmToken::getFcmToken).orElse(null);
        result.put("hasToken", token != null);
        if (customerApp == null) {
            result.put("error", "Customer push not configured on server");
        } else if (token == null) {
            result.put("error", "No app registered for " + mobileNumber + " — log in to the customer app (v1.0.23+) on that phone first");
        } else {
            int sent = sendPushToTokens(title, body, List.of(token));
            result.put("sent", sent > 0);
            if (sent == 0) {
                result.put("error", customerTokenRepo.findByMobileNumber(mobileNumber).isEmpty()
                        ? "Token was stale (app uninstalled or reinstalled) and has been removed — open the app on that phone to re-register"
                        : "FCM rejected the push — see server log");
            }
        }
        log.info("[FCM] Test push to {}: {}", mobileNumber, result);
        return result;
    }

    private int sendPushToTokens(String title, String body, List<String> tokens) {
        return sendPushToTokens(title, body, tokens, null);
    }

    /** data: extra key/values for the app, e.g. {"nid": "123"} so taps can be counted. */
    private int sendPushToTokens(String title, String body, List<String> tokens, Map<String, String> data) {
        if (customerApp == null) {
            log.warn("[FCM] Customer Firebase app not initialized — skipping customer push");
            return 0;
        }
        if (tokens.isEmpty()) return 0;

        FirebaseMessaging messaging = FirebaseMessaging.getInstance(customerApp);
        int sent = 0;
        List<String> staleTokens = new ArrayList<>();
        // FCM multicast caps out at 500 tokens per call — chunk if needed.
        for (int i = 0; i < tokens.size(); i += 500) {
            List<String> chunk = tokens.subList(i, Math.min(i + 500, tokens.size()));
            MulticastMessage.Builder mb = MulticastMessage.builder();
            if (data != null && !data.isEmpty()) mb.putAllData(data);
            MulticastMessage message = mb
                    .addAllTokens(chunk)
                    .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                    .setAndroidConfig(AndroidConfig.builder()
                            .setPriority(AndroidConfig.Priority.HIGH)
                            .setNotification(AndroidNotification.builder()
                                    .setChannelId("promotions")
                                    .setSound("default")
                                    .build())
                            .build())
                    .setApnsConfig(ApnsConfig.builder()
                            .setAps(Aps.builder().setSound("default").build())
                            .build())
                    .build();
            try {
                BatchResponse response = messaging.sendEachForMulticast(message);
                sent += response.getSuccessCount();
                List<SendResponse> responses = response.getResponses();
                for (int j = 0; j < responses.size(); j++) {
                    SendResponse r = responses.get(j);
                    if (r.isSuccessful()) continue;
                    FirebaseMessagingException ex = r.getException();
                    MessagingErrorCode code = ex != null ? ex.getMessagingErrorCode() : null;
                    log.warn("[FCM] Customer push failed for token {}...: {} ({})",
                            chunk.get(j).substring(0, Math.min(10, chunk.get(j).length())),
                            code, ex != null ? ex.getMessage() : "unknown");
                    if (code == MessagingErrorCode.UNREGISTERED || code == MessagingErrorCode.INVALID_ARGUMENT) {
                        staleTokens.add(chunk.get(j));
                    }
                }
            } catch (Exception e) {
                log.error("[FCM] Broadcast chunk failed: {}", e.getMessage());
            }
        }
        if (!staleTokens.isEmpty()) {
            customerTokenRepo.deleteByFcmTokenIn(staleTokens);
            log.info("[FCM] Removed {} stale customer token(s)", staleTokens.size());
        }
        log.info("[FCM] Broadcast push sent to {}/{} customer devices", sent, tokens.size());
        return sent;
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
                // iOS has no equivalent of the Android data-message service, so
                // a data-only push never surfaces on an iPhone/iPad while the
                // app is backgrounded. Give APNs a visible alert for alerts and
                // reminders (Android ignores the APNs block entirely).
                if (title != null && !"silence".equals(type)) {
                    Aps.Builder aps = Aps.builder()
                            .setAlert(ApsAlert.builder().setTitle(title).setBody(body != null ? body : "").build());
                    if (!muted) aps.setSound("default");
                    builder.setApnsConfig(ApnsConfig.builder()
                            .putHeader("apns-priority", "10")
                            .setAps(aps.build())
                            .build());
                }
                String response = FirebaseMessaging.getInstance().send(builder.build());
                log.info("[FCM] Sent type={} → {} ({})", type, token.substring(0, 10) + "...", response);
            } catch (Exception e) {
                log.error("[FCM] Failed to send type={} to token {}: {}", type,
                        token.substring(0, 10) + "...", e.getMessage());
            }
        }
    }
}
