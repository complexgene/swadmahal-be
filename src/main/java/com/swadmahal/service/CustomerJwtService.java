package com.swadmahal.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * JWT service for customer authentication.
 *
 * Generates tokens containing customerId + phone.
 * Secret from {@code customer.jwt.secret} property. Expiry: 365 days.
 */
@Slf4j
@Service
public class CustomerJwtService {

    private static final String CLAIM_CUSTOMER_ID = "customerId";
    private static final String CLAIM_PHONE       = "phone";

    @Value("${customer.jwt.secret:swadmahal-customer-secret-key-2024}")
    private String jwtSecret;

    @Value("${customer.jwt.expiry-days:365}")
    private int expiryDays;

    // ── Key ───────────────────────────────────────────────────────────────────

    private SecretKey key() {
        byte[] keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            byte[] padded = new byte[32];
            System.arraycopy(keyBytes, 0, padded, 0, keyBytes.length);
            return Keys.hmacShaKeyFor(padded);
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    // ── Token Generation ──────────────────────────────────────────────────────

    /**
     * Generates a permanent JWT for an authenticated customer.
     *
     * @param customerId the database ID of the customer
     * @param phone      10-digit phone number
     * @return signed JWT string
     */
    public String generateToken(Long customerId, String phone) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(customerId))
                .claim(CLAIM_CUSTOMER_ID, customerId)
                .claim(CLAIM_PHONE, phone)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(expiryDays, ChronoUnit.DAYS)))
                .signWith(key())
                .compact();
    }

    // ── Token Validation ──────────────────────────────────────────────────────

    /**
     * Validates a customer token and extracts the customerId.
     *
     * @param token the raw JWT string (without "Bearer " prefix)
     * @return customerId, or null if token is invalid / expired
     */
    /** Phone number from a valid customer token, or null. */
    public String validateAndGetPhone(String token) {
        try {
            Object phone = parseClaims(token).get(CLAIM_PHONE);
            return phone != null ? phone.toString() : null;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    public Long validateAndGetCustomerId(String token) {
        try {
            Claims claims = parseClaims(token);
            Object cid = claims.get(CLAIM_CUSTOMER_ID);
            if (cid instanceof Integer) return ((Integer) cid).longValue();
            if (cid instanceof Long)    return (Long) cid;
            return null;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("[CustomerJWT] Token validation failed: {}", e.getMessage());
            return null;
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
