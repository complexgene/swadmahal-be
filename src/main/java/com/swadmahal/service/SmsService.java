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
