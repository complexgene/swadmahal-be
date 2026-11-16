package com.swadmahal.service;

import com.swadmahal.model.StockLog;
import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class SmsService {

    @Value("${twilio.account-sid:}")
    private String accountSid;

    @Value("${twilio.auth-token:}")
    private String authToken;

    @Value("${twilio.from-number:}")
    private String fromNumber;

    @Value("${twilio.enabled:false}")
    private boolean smsEnabled;

    @Value("${stock.sms.recipient:}")
    private String recipientPhone;

    @PostConstruct
    public void init() {
        if (smsEnabled && !accountSid.isBlank() && !authToken.isBlank()) {
            Twilio.init(accountSid, authToken);
            log.info("[SMS] Twilio initialised. Alerts will go to: {}", recipientPhone);
        } else {
            log.info("[SMS] Twilio disabled or credentials not set — log-only mode.");
        }
    }

    /**
     * Sends a single SMS to the configured recipient listing all below-threshold items.
     */
    public void sendThresholdAlerts(List<StockLog> belowThreshold) {
        if (belowThreshold.isEmpty()) return;

        String message = buildMessage(belowThreshold);
        log.info("[SMS] Alert message:\n{}", message);

        if (!smsEnabled || accountSid.isBlank() || fromNumber.isBlank() || recipientPhone.isBlank()) {
            log.warn("[SMS] Twilio not configured — logged only.");
            return;
        }

        try {
            Message msg = Message.creator(
                    new PhoneNumber(recipientPhone),
                    new PhoneNumber(fromNumber),
                    message
            ).create();
            log.info("[SMS] Sent — SID: {}", msg.getSid());
        } catch (Exception e) {
            log.error("[SMS] Failed to send: {}", e.getMessage());
        }
    }

    /**
     * Sends a single SMS to an arbitrary customer number — used as the
     * fallback channel for broadcast promos when a customer has no
     * registered FCM token (i.e. hasn't installed/logged into the app).
     * Returns true if the send succeeded (or would have, in log-only mode is
     * still false — caller should treat false as "not actually delivered").
     */
    public boolean sendSms(String toPhone, String message) {
        if (!smsEnabled || accountSid.isBlank() || fromNumber.isBlank()) {
            log.warn("[SMS] Twilio not configured — skipping send to {}", toPhone);
            return false;
        }
        try {
            Message msg = Message.creator(
                    new PhoneNumber(formatIndianNumber(toPhone)),
                    new PhoneNumber(fromNumber),
                    message
            ).create();
            log.info("[SMS] Sent to {} — SID: {}", toPhone, msg.getSid());
            return true;
        } catch (Exception e) {
            log.error("[SMS] Failed to send to {}: {}", toPhone, e.getMessage());
            return false;
        }
    }

    /** Customer numbers are stored as plain 10-digit strings; Twilio needs E.164 (+91...). */
    private String formatIndianNumber(String phone) {
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() == 10) return "+91" + digits;
        if (digits.startsWith("91") && digits.length() == 12) return "+" + digits;
        return phone.startsWith("+") ? phone : "+" + digits;
    }

    private String buildMessage(List<StockLog> items) {
        StringBuilder sb = new StringBuilder("Swadmahal Stock Alert - Items to bring today:\n");
        for (StockLog log : items) {
            sb.append("- ").append(log.getStockItem().getName())
              .append(": ").append(log.getQuantity())
              .append(" ").append(log.getStockItem().getUnit())
              .append(" (min ").append(log.getStockItem().getThresholdQuantity()).append(")\n");
        }
        sb.append("Please bring sufficient stock.");
        return sb.toString();
    }
}
