package com.swadmahal.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.service.RiderJwtService;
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
 * Servlet filter that guards /rider/api/ paths with JWT authentication.
 *
 * Skipped (no auth required):
 *   - /rider/api/auth/otp/send
 *   - /rider/api/auth/otp/verify
 *   - /rider/api/auth/register
 *   - /rider/api/auth/upload-image
 *
 * All other /rider/api/ paths require a valid "Authorization: Bearer <token>" header.
 * On success, sets request attribute "riderId" (Long) for downstream use.
 *
 * Note: context-path is /v1, so the filter sees paths like /rider/api/...
 */
@Slf4j
@RequiredArgsConstructor
public class RiderJwtFilter implements Filter {

    public static final String ATTR_RIDER_ID = "riderId";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/rider/api/auth/otp/send",
            "/rider/api/auth/otp/verify",
            "/rider/api/auth/register",
            "/rider/api/auth/upload-image"
    );

    private final RiderJwtService jwtService;
    private final ObjectMapper    objectMapper;

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest  req  = (HttpServletRequest)  servletRequest;
        HttpServletResponse resp = (HttpServletResponse) servletResponse;

        String path = req.getServletPath();

        // Allow pre-flight CORS, non-rider paths, internal server-to-server calls, and public paths through
        if (!path.startsWith("/rider/api/") || path.startsWith("/rider/api/internal/")
                || isPublic(path) || "OPTIONS".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(req, resp);
            return;
        }

        // Extract token from Authorization header
        String header = req.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            sendUnauthorized(resp, "Missing Authorization header.");
            return;
        }

        String token   = header.substring(7).trim();
        Long   riderId = jwtService.validateAndGetRiderId(token);

        if (riderId == null) {
            sendUnauthorized(resp, "Invalid or expired token.");
            return;
        }

        // Attach riderId so controllers can use it without re-parsing
        req.setAttribute(ATTR_RIDER_ID, riderId);
        chain.doFilter(req, resp);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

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
