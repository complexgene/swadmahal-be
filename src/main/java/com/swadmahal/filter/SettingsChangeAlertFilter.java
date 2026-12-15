package com.swadmahal.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.service.OwnerAlertService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * Tells the owner (push to their phone) whenever a staff member changes a
 * business setting from the partner app: delivery charge, rider pay, outlet
 * open/closed & hours & minimum order, price discount/markup, first-order
 * discount, promo codes, order-notification pause, app update rules.
 * Watches successful requests only; never blocks or alters them.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettingsChangeAlertFilter extends OncePerRequestFilter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a");

    private final OwnerAlertService ownerAlertService;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String m = req.getMethod();
        if (!("POST".equals(m) || "PATCH".equals(m) || "PUT".equals(m) || "DELETE".equals(m))) return true;
        return describe(req.getServletPath(), m, Map.of()) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        ContentCachingRequestWrapper wrapped = new ContentCachingRequestWrapper(req, 16_384);
        chain.doFilter(wrapped, res);
        if (res.getStatus() < 200 || res.getStatus() >= 300) return;
        try {
            Map<String, Object> body = Map.of();
            byte[] raw = wrapped.getContentAsByteArray();
            if (raw.length > 0) {
                Object parsed = JSON.readValue(new String(raw, StandardCharsets.UTF_8), Object.class);
                if (parsed instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) map;
                    body = m;
                }
            }
            String what = describe(req.getServletPath(), req.getMethod(), body);
            if (what != null) {
                String at = LocalTime.now(ZoneId.of("Asia/Kolkata")).format(TIME);
                ownerAlertService.alert("⚙️ Setting changed", what + " — " + at);
            }
        } catch (Exception e) {
            log.debug("[OwnerAlert] could not describe {}: {}", req.getServletPath(), e.getMessage());
        }
    }

    /** Human description of the change, or null if this request isn't a watched setting. */
    static String describe(String path, String method, Map<String, Object> b) {
        if (path == null) return null;
        String ch = "online".equalsIgnoreCase(str(b.get("channel"))) ? " (online)" : b.containsKey("channel") ? " (dine-in)" : "";
        switch (path) {
            case "/delivery/settings": {
                StringBuilder s = new StringBuilder("Delivery charge");
                if (b.containsKey("enabled")) s.append(" turned ").append(Boolean.parseBoolean(str(b.get("enabled"))) ? "ON" : "OFF");
                if (b.containsKey("freeKm") || b.containsKey("perKmRate")) {
                    s.append(" · free ").append(num(b.get("freeKm"), "?")).append(" km, ₹").append(num(b.get("perKmRate"), "?")).append("/km after");
                }
                return s.toString();
            }
            case "/delivery/rider-settings":
                return "Rider pay changed · ₹" + num(b.get("baseFee"), "?") + " for first " + num(b.get("baseKm"), "?")
                        + " km, then ₹" + num(b.get("perKmRate"), "?") + "/km";
            case "/outlet/settings": {
                StringBuilder s = new StringBuilder("Outlet");
                if (b.containsKey("mode")) {
                    String mode = str(b.get("mode"));
                    s.append(" set to ").append("OPEN".equals(mode) ? "OPEN (forced)" : "CLOSED".equals(mode) ? "CLOSED (forced)" : "automatic hours");
                }
                if (b.containsKey("openTime")) s.append(" · opens at ").append(time12(str(b.get("openTime"))));
                if (b.containsKey("closeTime")) s.append(" · closes at ").append(time12(str(b.get("closeTime"))));
                if (b.containsKey("minOrderEnabled") || b.containsKey("minOrderAmount")) {
                    s.append(" · minimum order ").append(Boolean.parseBoolean(str(b.get("minOrderEnabled"))) ? "₹" + num(b.get("minOrderAmount"), "?") : "off");
                }
                return s.toString();
            }
            case "/menu/config/global-discount":
                return "Discount on all items set to " + num(b.get("percent"), "?") + "%" + ch;
            case "/menu/config/global-markup":
                return "Price markup on all items set to " + num(b.get("percent"), "?") + "%" + ch;
            case "/menu/config/first-order-discount":
                return Boolean.TRUE.equals(b.get("enabled"))
                        ? "First-order discount ON · " + num(b.get("percent"), "?") + "% up to ₹" + num(b.get("capRupees"), "?")
                        : "First-order discount turned OFF";
            case "/menu/config/support-phone":
                return "Customer support number → " + b.getOrDefault("phone", "?");
            case "/menu/config/online-payment":
                return "Online payment turned " + (Boolean.TRUE.equals(b.get("enabled")) ? "ON" : "OFF");
            case "/menu/config/fees": {
                StringBuilder s = new StringBuilder("Order fees changed");
                if (b.containsKey("packagingChargePerOrder")) s.append(" · packaging ₹").append(num(b.get("packagingChargePerOrder"), "?")).append("/order");
                if (b.containsKey("platformFee")) s.append(" · platform fee ₹").append(num(b.get("platformFee"), "?")).append("/order");
                return s.toString();
            }
            case "/menu/config/announcement": {
                String t = str(b.get("text")).trim();
                if (t.length() > 80) t = t.substring(0, 77) + "…";
                return Boolean.TRUE.equals(b.get("enabled"))
                        ? "Announcement ON: \"" + t + "\""
                        : "Announcement turned OFF";
            }
            case "/menu/config/pause-notifications": {
                String mins = num(b.get("minutes"), "0");
                return "0".equals(mins) ? "Order notifications resumed" : "Order notifications PAUSED for " + mins + " min";
            }
            case "/menu/config/app-version":
                return "Partner app minimum version set to " + str(b.get("minPartnerVersion"));
            case "/menu/config/customer-app-version":
                return "Customer app update rules changed";
            case "/promo-codes":
                return "POST".equals(method) ? "Promo code created: " + str(b.get("code")) + promoDetails(b) : null;
            default:
                if (path.startsWith("/promo-codes/") && !path.equals("/promo-codes/validate")) {
                    if ("DELETE".equals(method)) return "Promo code deleted (#" + path.substring(13) + ")";
                    if (b.containsKey("active")) {
                        return "Promo code #" + path.substring(13) + " turned " + (Boolean.parseBoolean(str(b.get("active"))) ? "ON" : "OFF");
                    }
                    return "Promo code #" + path.substring(13) + " edited" + promoDetails(b);
                }
                return null;
        }
    }

    /** "10:30" → "10:30 AM", "23:00" → "11:00 PM". */
    static String time12(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            int h = Integer.parseInt(p[0]);
            return (h % 12 == 0 ? 12 : h % 12) + ":" + p[1] + (h < 12 ? " AM" : " PM");
        } catch (Exception e) {
            return hhmm;
        }
    }

    private static String promoDetails(Map<String, Object> b) {
        StringBuilder s = new StringBuilder();
        if (b.containsKey("discountPercent")) s.append(" · ").append(num(b.get("discountPercent"), "?")).append("%");
        if (b.containsKey("capRupees")) s.append(" up to ₹").append(num(b.get("capRupees"), "?"));
        if (b.containsKey("minOrderValue")) s.append(" · min ₹").append(num(b.get("minOrderValue"), "?"));
        return s.toString();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String num(Object o, String dflt) {
        if (o == null) return dflt;
        if (o instanceof Number n) return n.doubleValue() == Math.rint(n.doubleValue()) ? String.valueOf(n.longValue()) : n.toString();
        return o.toString();
    }
}
