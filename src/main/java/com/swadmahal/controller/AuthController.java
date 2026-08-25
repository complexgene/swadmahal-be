package com.swadmahal.controller;

import com.swadmahal.model.Customer;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.RiderOtpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Auth endpoints for the customer Flutter app.
 *
 * POST /v1/api/auth/otp/send?phone=   — send OTP via Twilio Verify V2
 * POST /v1/api/auth/otp/verify?phone=&otp= — verify OTP, upsert Customer, return JWT
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final RiderOtpService    otpService;
    private final CustomerRepository customerRepository;
    private final CustomerJwtService customerJwtService;

    @PostMapping("/otp/send")
    public ResponseEntity<Map<String, Object>> sendOtp(@RequestParam String phone) {
        log.info("[Auth] OTP send request for {}", phone);
        if (phone == null || !phone.matches("\\d{10}")) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "message", "Invalid phone number"));
        }
        try {
            otpService.sendOtp(phone);
            return ResponseEntity.ok(Map.of("success", true, "message", "OTP sent"));
        } catch (Exception e) {
            log.error("[Auth] OTP send failed for {}: {}", phone, e.getMessage());
            return ResponseEntity.internalServerError()
                    .body(Map.of("success", false, "message", "Failed to send OTP. Please try again."));
        }
    }

    @PostMapping("/otp/verify")
    public ResponseEntity<Map<String, Object>> verifyOtp(
            @RequestParam String phone,
            @RequestParam String otp) {

        log.info("[Auth] OTP verify request for {}", phone);
        if (phone == null || !phone.matches("\\d{10}")) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "message", "Invalid phone number"));
        }

        boolean valid = otpService.verifyOtp(phone, otp);
        if (!valid) {
            return ResponseEntity.ok(Map.of("success", false, "message", "Invalid or expired OTP"));
        }

        // Upsert customer — create on first login, fetch on subsequent logins
        Optional<Customer> existing = customerRepository.findByPhone(phone);
        boolean newCustomer = existing.isEmpty();

        Customer customer;
        if (newCustomer) {
            customer = new Customer();
            customer.setPhone(phone);
            customer = customerRepository.save(customer);
            log.info("[Auth] New customer created — id={} phone={}", customer.getId(), phone);
        } else {
            customer = existing.get();
            log.info("[Auth] Existing customer login — id={} phone={}", customer.getId(), phone);
        }

        String token = customerJwtService.generateToken(customer.getId(), phone);

        Map<String, Object> body = new HashMap<>();
        body.put("success", true);
        body.put("token", token);
        body.put("customerId", customer.getId());
        body.put("name", customer.getName());
        body.put("phone", phone);
        body.put("newCustomer", newCustomer);
        return ResponseEntity.ok(body);
    }
}
