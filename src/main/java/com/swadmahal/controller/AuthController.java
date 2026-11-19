package com.swadmahal.controller;

import com.swadmahal.model.Customer;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.AccountDeletionService;
import com.swadmahal.service.FcmService;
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
    private final FcmService         fcmService;
    private final AccountDeletionService accountDeletionService;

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
            fcmService.sendToPartner("📲 New App Install", "A new customer just logged in: " + phone);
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

    /**
     * Sets the customer's name — asked for right after OTP verification on
     * first registration, so delivery riders can call customers by name
     * instead of just reading out the phone number.
     * PATCH /v1/api/auth/customer/{customerId}/name
     * Body: { "name": "Priya Sharma" }
     */
    @PatchMapping("/customer/{customerId}/name")
    public ResponseEntity<Map<String, Object>> setCustomerName(
            @PathVariable Long customerId,
            @RequestBody Map<String, String> body) {
        String name = body.get("name");
        if (name == null || name.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Name is required"));
        }
        Customer customer = customerRepository.findById(customerId).orElse(null);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }
        customer.setName(name.trim());
        customerRepository.save(customer);
        log.info("[Auth] Customer {} name set: {}", customerId, name.trim());
        return ResponseEntity.ok(Map.of("success", true, "name", customer.getName()));
    }

    /**
     * Deletes the calling customer's account. The customer is taken from
     * their JWT, never from the URL, so nobody can delete someone else.
     * DELETE /v1/api/auth/customer/me  (Authorization: Bearer <token>)
     */
    @DeleteMapping("/customer/me")
    public ResponseEntity<Map<String, Object>> deleteMyAccount(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7) : null;
        Long customerId = token != null ? customerJwtService.validateAndGetCustomerId(token) : null;
        if (customerId == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "message", "Please log in again"));
        }
        if (!accountDeletionService.deleteCustomer(customerId)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("success", true));
    }
}
