package com.swadmahal.service;

import com.twilio.Twilio;
import com.twilio.rest.verify.v2.service.Verification;
import com.twilio.rest.verify.v2.service.VerificationCheck;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Rider OTP service using Twilio Verify V2.
 *
 * Twilio manages OTP generation, delivery, and verification — we never touch the code.
 * Requires: twilio.account-sid, twilio.auth-token, twilio.verify-service-sid
 */
@Slf4j
@Service
public class RiderOtpService {

    @Value("${twilio.account-sid:}")
    private String accountSid;

    @Value("${twilio.auth-token:}")
    private String authToken;

    @Value("${twilio.verify-service-sid:}")
    private String verifyServiceSid;

    private boolean twilioReady = false;

    // Google Play reviewer test account — lets reviewers log in without a real
    // Indian SIM to receive SMS. Never routes to Twilio for this number.
    /** Also exempts the reviewer from outlet hours and the delivery radius. */
    public static final String REVIEWER_PHONE = "9999999999";
    private static final String REVIEWER_OTP = "123456";

    @PostConstruct
    public void init() {
        if (!accountSid.isBlank() && !authToken.isBlank() && !verifyServiceSid.isBlank()) {
            Twilio.init(accountSid, authToken);
            twilioReady = true;
            log.info("[RiderOTP] Twilio Verify initialised. Service SID: {}", verifyServiceSid);
        } else {
            log.warn("[RiderOTP] Twilio credentials not fully configured — dev mode (code=123456).");
        }
    }

    public void sendOtp(String phone) {
        if (REVIEWER_PHONE.equals(phone)) {
            log.info("[RiderOTP] Reviewer test number {} — skipping Twilio send", phone);
            return;
        }
        String e164 = "+91" + phone;
        log.info("[RiderOTP] Sending Twilio Verify OTP to {}", e164);

        if (!twilioReady) {
            log.warn("[RiderOTP] Dev mode — skipping send for {}", e164);
            return;
        }

        try {
            Verification v = Verification.creator(verifyServiceSid, e164, "sms").create();
            log.info("[RiderOTP] Twilio Verify send status={} for {}", v.getStatus(), e164);
        } catch (Exception e) {
            log.error("[RiderOTP] Twilio send failed for {}: {}", e164, e.getMessage());
            throw new RuntimeException("Failed to send OTP. Please try again.");
        }
    }

    public boolean verifyOtp(String phone, String code) {
        if (REVIEWER_PHONE.equals(phone)) {
            boolean valid = REVIEWER_OTP.equals(code.trim());
            log.info("[RiderOTP] Reviewer test number {} — bypass verify: {}", phone, valid);
            return valid;
        }
        String e164 = "+91" + phone;
        log.info("[RiderOTP] Verifying OTP for {}", e164);

        if (!twilioReady) {
            boolean ok = "123456".equals(code.trim());
            log.warn("[RiderOTP] Dev mode verification for {}: {}", e164, ok);
            return ok;
        }

        try {
            VerificationCheck check = VerificationCheck.creator(verifyServiceSid)
                    .setTo(e164)
                    .setCode(code.trim())
                    .create();
            boolean approved = "approved".equalsIgnoreCase(check.getStatus());
            log.info("[RiderOTP] Verify check status={} for {}", check.getStatus(), e164);
            return approved;
        } catch (Exception e) {
            log.error("[RiderOTP] Twilio verify failed for {}: {}", e164, e.getMessage());
            return false;
        }
    }
}
