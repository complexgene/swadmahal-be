package com.swadmahal.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.service.CustomerJwtService;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

/**
 * Servlet filter that guards /customer/** and /payments/** paths with JWT authentication.
 *
 * Public (no auth required):
 *   - /api/auth/otp/send
 *   - /api/auth/otp/verify
 *   - /customer/device-token (guest push registration)
 *
 * All other /customer/** and /payments/** paths require a valid "Authorization: Bearer <token>"
 * header, so only a logged-in customer can start a Razorpay payment.
 * On success, sets request attribute "customerId" (Long) for downstream use.
 *
 * Note: context-path is /v1, so the full URLs are /v1/customer/** and /v1/payments/**.
 */
@Slf4j
@RequiredArgsConstructor
public class CustomerJwtFilter implements Filter {

    public static final String ATTR_CUSTOMER_ID = "customerId";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/auth/otp/send",
            "/api/auth/otp/verify",
            "/customer/device-token"      // push registration before login (guests)
    );

    private final CustomerJwtService jwtService;
    private final ObjectMapper       objectMapper;

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest  req  = (HttpServletRequest)  servletRequest;
        HttpServletResponse resp = (HttpServletResponse) servletResponse;

        String path = req.getServletPath();

        // Allow pre-flight CORS and unguarded paths through
        if (!isGuarded(path) || isPublic(path) || "OPTIONS".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(req, resp);
            return;
        }

        // Extract token from Authorization header
        String header = req.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            sendUnauthorized(resp, "Missing Authorization header.");
            return;
        }

        String token      = header.substring(7).trim();
        Long   customerId = jwtService.validateAndGetCustomerId(token);

        if (customerId == null) {
            sendUnauthorized(resp, "Invalid or expired token.");
            return;
        }

        // Attach customerId so controllers can use it without re-parsing
        req.setAttribute(ATTR_CUSTOMER_ID, customerId);
        chain.doFilter(req, resp);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isGuarded(String path) {
        return path.startsWith("/customer/") || path.startsWith("/payments/");
    }

    private boolean isPublic(String path) {
        for (String pub : PUBLIC_PATHS) {
            if (path.equals(pub) || path.endsWith(pub)) return true;
        }
        return false;
    }

    private void sendUnauthorized(HttpServletResponse resp, String message) throws IOException {
        resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(
            objectMapper.writeValueAsString(Map.of("success", false, "message", message))
        );
    }
}
