package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Personalised messages to a group of customers chosen in the partner app's
 * Reach tab: a push notification for customers whose app is registered, an
 * SMS (Twilio) for everyone else. "{name}" is replaced with each customer's
 * first name. SMS can't carry links — Indian carriers reject them from our
 * (foreign, non-DLT) Twilio number — so a message with a link is refused for SMS.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CampaignService {

    public static final int MAX_RECIPIENTS = 300;
    /** Rough Twilio price per SMS to India, for the preview. */
    public static final double SMS_COST_INR = 7.0;

    private static final Pattern LINK = Pattern.compile(
            "(https?://|www\\.|\\b[a-z0-9-]+\\.(in|com|net|org|co|app|link|ly|me|io)\\b)", Pattern.CASE_INSENSITIVE);

    private final JdbcTemplate jdbc;
    private final FcmService fcmService;
    private final SmsService smsService;
    private final GuestPushService guestPushService;
    private final NotificationTrackingService tracking;

    public record Result(int push, int sms, int pushFailed, int smsFailed, int skipped, double smsCostInr,
                         List<String> failedPhones, boolean dryRun, int guests) {}

    public int guestDeviceCount() {
        return guestPushService.guestTokens().size();
    }

    public static boolean hasLink(String text) {
        return text != null && LINK.matcher(text).find();
    }

    static String personalise(String template, String name) {
        String first = name == null ? "" : name.trim().split("\\s+")[0];
        if (first.matches("\\d+")) first = "";               // name field holds the phone number
        String out = template.replace("{name}", first);
        return out.replaceAll(" {2,}", " ").replaceAll(" ([,!.?])", "$1").trim();
    }

    public Result send(List<String> phones, String title, String message, boolean dryRun) {
        return send(phones, title, message, dryRun, false);
    }

    /** includeGuests: also push to app installs that haven't logged in ({name} left blank). */
    public Result send(List<String> phones, String title, String message, boolean dryRun, boolean includeGuests) {
        if (phones == null) phones = List.of();
        if (phones.isEmpty() && !includeGuests) throw new IllegalArgumentException("Choose at least one customer");
        if (phones.size() > MAX_RECIPIENTS) {
            throw new IllegalArgumentException("At most " + MAX_RECIPIENTS + " customers per send");
        }
        if (message == null || message.isBlank()) throw new IllegalArgumentException("Message is empty");
        String pushTitle = title == null || title.isBlank() ? "Swadmahal" : title.trim();

        Set<String> withToken = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM customer_fcm_tokens", String.class));
        Map<String, String> names = new HashMap<>();
        jdbc.query("SELECT mobile_number, MAX(customer_name) n FROM orders GROUP BY mobile_number",
                rs -> { names.put(rs.getString(1), rs.getString(2)); });
        jdbc.query("SELECT phone, name FROM customers", rs -> {
            if (rs.getString(2) != null && !rs.getString(2).isBlank()) names.put(rs.getString(1), rs.getString(2));
        });

        boolean smsBlocked = hasLink(message);
        // Track taps on the push part (not SMS): one send row per Reach broadcast.
        Long sendId = dryRun ? null : tracking.newSend("REACH", null, pushTitle, message);
        Map<String, String> data = sendId == null ? null : NotificationTrackingService.data(sendId);
        List<NotificationTrackingService.Recipient> recipients = new ArrayList<>();
        int push = 0, sms = 0, pushFailed = 0, smsFailed = 0, skipped = 0;
        List<String> failed = new ArrayList<>();
        for (String raw : new LinkedHashSet<>(phones)) {
            String phone = raw == null ? "" : raw.replaceAll("[^0-9]", "");
            if (!phone.matches("[6-9][0-9]{9}")) { skipped++; continue; }
            String text = personalise(message, names.get(phone));
            if (withToken.contains(phone)) {
                if (dryRun) { push++; continue; }
                if (fcmService.pushToCustomer(phone, pushTitle, text, data)) {
                    push++;
                    recipients.add(new NotificationTrackingService.Recipient(phone, phone, null));
                }
                else { pushFailed++; failed.add(phone); }
            } else if (smsBlocked) {
                skipped++;
            } else {
                if (dryRun) { sms++; continue; }
                if (smsService.sendSms(phone, text)) sms++;
                else { smsFailed++; failed.add(phone); }
            }
        }
        int guests = 0;
        if (includeGuests) {
            if (dryRun) {
                guests = guestPushService.guestTokens().size();
            } else {
                Map<String, String> guestTokens = guestPushService.guestTokensByVisitor();
                int[] g = guestPushService.sendToTokens(new ArrayList<>(guestTokens.values()), pushTitle,
                        personalise(message, null), data);
                guestTokens.keySet().forEach(v -> recipients.add(new NotificationTrackingService.Recipient("v:" + v, null, null)));
                guests = g[0];
                pushFailed += g[1];
            }
        }
        if (sendId != null) tracking.addRecipients(sendId, recipients);
        if (!dryRun) {
            log.info("[Campaign] \"{}\" → push {}, sms {}, failed {}/{}, skipped {}",
                    pushTitle, push, sms, pushFailed, smsFailed, skipped);
        }
        return new Result(push, sms, pushFailed, smsFailed, skipped, sms * SMS_COST_INR, failed, dryRun, guests);
    }
}
