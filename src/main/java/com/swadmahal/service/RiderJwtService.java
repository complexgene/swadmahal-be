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
 * Simple JWT service for rider authentication.
 *
 * Generates two types of tokens:
 *  - Full token  : contains riderId + phone, expiry from rider.jwt.expiry-days (default 365 days)
 *  - Temp token  : contains phone only, 10-minute expiry — used to authorise /register before riderId exists
 */
@Slf4j
@Service
public class RiderJwtService {

    private static final String CLAIM_RIDER_ID = "riderId";
    private static final String CLAIM_PHONE    = "phone";
    private static final String CLAIM_TEMP     = "temp";

    @Value("${rider.jwt.secret:swadmahal-rider-secret-key-2024}")
    private String jwtSecret;

    @Value("${rider.jwt.expiry-days:3650}")
    private int expiryDays;

    // ── Key ───────────────────────────────────────────────────────────────────

    private SecretKey key() {
        // Ensure the key is at least 256 bits for HMAC-SHA256
        byte[] keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            // Pad with zeros to 32 bytes
            byte[] padded = new byte[32];
            System.arraycopy(keyBytes, 0, padded, 0, keyBytes.length);
            return Keys.hmacShaKeyFor(padded);
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    // ── Token Generation ──────────────────────────────────────────────────────

    /**
     * Generates a permanent JWT for an authenticated rider.
     *
     * @param riderId the database ID of the rider
     * @param phone   10-digit phone number
     * @return signed JWT string
     */
    public String generateToken(Long riderId, String phone) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(riderId))
                .claim(CLAIM_RIDER_ID, riderId)
                .claim(CLAIM_PHONE, phone)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(expiryDays, ChronoUnit.DAYS)))
                .signWith(key())
                .compact();
    }

    /**
     * Generates a short-lived temp token containing only the phone number.
     * Used to authenticate the /register call before a riderId exists.
     *
     * Expiry is generous (not seconds/minutes) because registration involves
     * picking/cropping two document photos, which can take riders well past
     * a tight window — a 10-minute expiry was observed failing real signups.
     *
     * @param phone 10-digit phone number
     * @return signed JWT string
     */
    public String generateTempToken(String phone) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(phone)
                .claim(CLAIM_PHONE, phone)
                .claim(CLAIM_TEMP, true)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(2, ChronoUnit.HOURS)))
                .signWith(key())
                .compact();
    }

    // ── Token Validation ──────────────────────────────────────────────────────

    /**
     * Validates a permanent rider token and extracts the riderId.
     *
     * @param token the raw JWT string (without "Bearer " prefix)
     * @return riderId, or null if token is invalid / expired
     */
    public Long validateAndGetRiderId(String token) {
        try {
            Claims claims = parseClaims(token);
            if (Boolean.TRUE.equals(claims.get(CLAIM_TEMP, Boolean.class))) {
                log.warn("[JWT] Temp token used where permanent token expected");
                return null;
            }
            Object rid = claims.get(CLAIM_RIDER_ID);
            if (rid instanceof Integer) return ((Integer) rid).longValue();
            if (rid instanceof Long)    return (Long) rid;
            return null;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("[JWT] Token validation failed: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Validates a temp token and extracts the phone number.
     *
     * @param token the raw JWT string (without "Bearer " prefix)
     * @return phone, or null if token is invalid / expired / not a temp token
     */
    public String validateTempTokenAndGetPhone(String token) {
        try {
            Claims claims = parseClaims(token);
            if (!Boolean.TRUE.equals(claims.get(CLAIM_TEMP, Boolean.class))) {
                log.warn("[JWT] Non-temp token used where temp token expected");
                return null;
            }
            return claims.get(CLAIM_PHONE, String.class);
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("[JWT] Temp token validation failed: {}", e.getMessage());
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
