package com.swadmahal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

/**
 * OTP service using MSG91's fully managed OTP API (v5).
 *
 * MSG91 generates, sends, and verifies the OTP on their side — we never
 * touch the actual code. This bypasses DLT template registration issues
 * because MSG91 owns pre-approved DLT templates for their managed OTP flow.
 *
 * Send:   POST https://control.msg91.com/api/v5/otp?mobile=91XXXXXXXXXX&authkey=...&template_id=...
 * Verify: POST https://control.msg91.com/api/v5/otp/verify?mobile=91XXXXXXXXXX&otp=XXXXXX&authkey=...
 * Resend: POST https://control.msg91.com/api/v5/otp/retry?mobile=91XXXXXXXXXX&authkey=...&retrytype=text
 */
@Slf4j
@Service
public class OtpService {

    private static final String MSG91_BASE = "https://control.msg91.com/api/v5/otp";

    // Google Play reviewer test account — lets reviewers log in without a real
    // Indian SIM to receive SMS. Never routes to MSG91 for this number.
    /** Also exempts the reviewer from outlet hours and the delivery radius. */
    public static final String REVIEWER_PHONE = "9999999999";
    private static final String REVIEWER_OTP = "123456";

    @Value("${msg91.auth-key}")
    private String authKey;

    @Value("${msg91.template-id}")
    private String templateId;

    @Value("${msg91.sender-id}")
    private String senderId;

    private final RestTemplate restTemplate = new RestTemplate();

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Asks MSG91 to send an OTP SMS to the given 10-digit Indian mobile number.
     * MSG91 generates the code and handles delivery — no local state needed.
     */
    public void sendOtp(String phone) {
        if (REVIEWER_PHONE.equals(phone)) {
            log.info("[OTP] Reviewer test number {} — skipping MSG91 send", phone);
            return;
        }
        log.info("[OTP] Sending MSG91 managed OTP to {}", phone);
        try {
            String url = MSG91_BASE
                    + "?template_id=" + templateId
                    + "&mobile=91" + phone
                    + "&authkey=" + authKey
                    + "&sender=" + senderId;

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            ResponseEntity<String> response = restTemplate.exchange(
                    url, HttpMethod.POST, new HttpEntity<>(headers), String.class);

            log.info("[OTP] MSG91 send response for {}: {} — {}",
                    phone, response.getStatusCode(), response.getBody());
        } catch (Exception e) {
            log.error("[OTP] MSG91 send failed for {}: {}", phone, e.getMessage());
            throw new RuntimeException("Failed to send OTP. Please try again.");
        }
    }

    /**
     * Asks MSG91 to verify the OTP the user entered.
     * Returns true if MSG91 confirms the code is valid.
     */
    public boolean verifyOtp(String phone, String otp) {
        if (REVIEWER_PHONE.equals(phone)) {
            boolean valid = REVIEWER_OTP.equals(otp.trim());
            log.info("[OTP] Reviewer test number {} — bypass verify: {}", phone, valid);
            return valid;
        }
        log.info("[OTP] Verifying MSG91 OTP for {}", phone);
        try {
            String url = MSG91_BASE + "/verify"
                    + "?mobile=91" + phone
                    + "&otp=" + otp.trim()
                    + "&authkey=" + authKey;

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            ResponseEntity<String> response = restTemplate.exchange(
                    url, HttpMethod.POST, new HttpEntity<>(headers), String.class);

            String body = response.getBody() != null ? response.getBody() : "";
            log.info("[OTP] MSG91 verify response for {}: {} — {}", phone, response.getStatusCode(), body);

            // MSG91 returns {"message":"...","type":"success"} on valid OTP
            boolean valid = response.getStatusCode().is2xxSuccessful()
                    && body.contains("\"type\":\"success\"");

            if (!valid) log.warn("[OTP] Verification failed for {} — response: {}", phone, body);
            return valid;
        } catch (Exception e) {
            log.error("[OTP] MSG91 verify failed for {}: {}", phone, e.getMessage());
            return false;
        }
    }
}
