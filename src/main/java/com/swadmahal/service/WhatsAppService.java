package com.swadmahal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * WhatsApp Cloud API (Meta) for Reach broadcasts.
 *
 * Marketing messages to customers who haven't written to us in the last 24h
 * must use a Meta-approved template, so the flow is: staff write a message in
 * Reach → {@link #createTemplate} submits it for approval → once APPROVED,
 * {@link #broadcast} sends it to the selected customers with their first name
 * filled in. Each send is logged in whatsapp_messages; Meta's webhook updates
 * delivered/read/failed and "STOP" replies land in whatsapp_optouts.
 *
 * Config (env on the VPS): WHATSAPP_TOKEN (system-user token),
 * WHATSAPP_PHONE_NUMBER_ID, WHATSAPP_WABA_ID, optional WHATSAPP_APP_SECRET
 * (webhook signature check) and WHATSAPP_VERIFY_TOKEN (webhook handshake).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppService {

    /** Meta's India marketing rate per delivered message, incl. 18% GST (Dec 2026: ₹0.8631 + GST). */
    public static final double MARKETING_COST_INR = 1.02;
    private static final String SIGNATURE = "\n\n— Swadmahal, Tarakeswar";
    private static final String FOOTER = "Reply STOP to stop offers";
    private static final String ORDER_URL = "https://sastabazaarcafe.in/app";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "whatsapp-broadcast");
        t.setDaemon(true);
        return t;
    });

    @Value("${WHATSAPP_TOKEN:}")
    private String token;
    @Value("${WHATSAPP_PHONE_NUMBER_ID:}")
    private String phoneNumberId;
    @Value("${WHATSAPP_WABA_ID:}")
    private String wabaId;
    @Value("${WHATSAPP_APP_SECRET:}")
    private String appSecret;
    @Value("${WHATSAPP_VERIFY_TOKEN:}")
    private String verifyToken;
    @Value("${whatsapp.graph-version:v23.0}")
    private String graphVersion;

    @EventListener(ApplicationReadyEvent.class)
    public void createTables() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS whatsapp_messages (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  broadcast_id VARCHAR(32) NOT NULL,
                  phone VARCHAR(15) NOT NULL,
                  template VARCHAR(512) NOT NULL,
                  wamid VARCHAR(128),
                  status VARCHAR(16) NOT NULL,
                  error VARCHAR(500),
                  created_at DATETIME NOT NULL,
                  updated_at DATETIME NOT NULL,
                  INDEX idx_wa_broadcast (broadcast_id),
                  INDEX idx_wa_wamid (wamid)
                )""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS whatsapp_optouts (
                  phone VARCHAR(15) PRIMARY KEY,
                  created_at DATETIME NOT NULL
                )""");
    }

    public boolean configured() {
        return !token.isBlank() && !phoneNumberId.isBlank() && !wabaId.isBlank();
    }

    // ── Status & templates ─────────────────────────────────────────────────

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", configured());
        out.put("costPerMessageInr", MARKETING_COST_INR);
        if (!configured()) {
            List<String> missing = new ArrayList<>();
            if (token.isBlank()) missing.add("WHATSAPP_TOKEN");
            if (phoneNumberId.isBlank()) missing.add("WHATSAPP_PHONE_NUMBER_ID");
            if (wabaId.isBlank()) missing.add("WHATSAPP_WABA_ID");
            out.put("missing", missing);
            return out;
        }
        try {
            JsonNode phone = get("/" + phoneNumberId + "?fields=display_phone_number,verified_name,quality_rating");
            out.put("phoneNumber", phone.path("display_phone_number").asText(null));
            out.put("verifiedName", phone.path("verified_name").asText(null));
            out.put("quality", phone.path("quality_rating").asText(null));
            out.put("templates", templates());
        } catch (Exception e) {
            out.put("error", e.getMessage());
        }
        return out;
    }

    /** Our templates (newest first): name, language, status, body text with {name}. */
    public List<Map<String, Object>> templates() throws Exception {
        JsonNode res = get("/" + wabaId + "/message_templates?limit=100"
                + "&fields=name,language,status,category,components,rejected_reason");
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode t : res.path("data")) {
            String name = t.path("name").asText();
            if (name.equals("hello_world")) continue; // Meta's sample
            String body = "";
            for (JsonNode c : t.path("components")) {
                if ("BODY".equals(c.path("type").asText())) body = c.path("text").asText();
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("language", t.path("language").asText());
            m.put("status", t.path("status").asText());
            m.put("category", t.path("category").asText());
            m.put("text", body.replace("{{1}}", "{name}"));
            m.put("personalised", body.contains("{{1}}"));
            String reason = t.path("rejected_reason").asText("");
            if (!reason.isBlank() && !"NONE".equals(reason)) m.put("rejectedReason", reason);
            list.add(m);
        }
        list.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("name")).reversed());
        return list;
    }

    /**
     * Submits a marketing template. {name} in the text becomes the customer's
     * first name. Adds our signature, a STOP footer and an "Order now" button.
     */
    public Map<String, Object> createTemplate(String message, String language) throws Exception {
        requireConfigured();
        String text = message == null ? "" : message.strip();
        if (text.length() < 10) throw new IllegalArgumentException("Message is too short");
        if (text.length() > 900) throw new IllegalArgumentException("Message is too long (max 900 characters)");
        String lang = "bn".equals(language) ? "bn" : "en";
        boolean personalised = text.contains("{name}");
        // Meta rejects a body that starts or ends with a variable.
        if (text.startsWith("{name}")) text = ("bn".equals(lang) ? "নমস্কার " : "Hi ") + text;
        String body = text.replaceFirst("\\{name}", "{{1}}").replace("{name}", "") + SIGNATURE;

        String name = "offer_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        ObjectNode req = mapper.createObjectNode();
        req.put("name", name);
        req.put("language", lang);
        req.put("category", "MARKETING");
        ArrayNode comps = req.putArray("components");
        ObjectNode b = comps.addObject();
        b.put("type", "BODY");
        b.put("text", body);
        if (personalised) {
            b.putObject("example").putArray("body_text").addArray().add("bn".equals(lang) ? "রাহুল" : "Rahul");
        }
        comps.addObject().put("type", "FOOTER").put("text", FOOTER);
        ObjectNode button = comps.addObject().put("type", "BUTTONS").putArray("buttons").addObject();
        button.put("type", "URL");
        button.put("text", "bn".equals(lang) ? "অর্ডার করুন" : "Order now");
        button.put("url", ORDER_URL);

        JsonNode res = post("/" + wabaId + "/message_templates", req);
        return Map.of("name", name, "language", lang, "status", res.path("status").asText("PENDING"));
    }

    public void deleteTemplate(String name) throws Exception {
        requireConfigured();
        send("DELETE", "/" + wabaId + "/message_templates?name=" + enc(name), null);
    }

    // ── Broadcast ──────────────────────────────────────────────────────────

    /** dryRun: counts only. Otherwise queues the sends and returns the broadcast id. */
    public Map<String, Object> broadcast(List<String> phones, String template, String language,
                                         boolean personalised, boolean dryRun) {
        requireConfigured();
        if (template == null || template.isBlank()) throw new IllegalArgumentException("Pick an approved message");
        Set<String> optedOut = new HashSet<>(jdbc.queryForList("SELECT phone FROM whatsapp_optouts", String.class));
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        int skipped = 0;
        for (String p : phones == null ? List.<String>of() : phones) {
            String d = p == null ? "" : p.replaceAll("\\D", "");
            if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
            if (!d.matches("[6-9]\\d{9}") || d.equals("9999999999")) { skipped++; continue; }
            if (optedOut.contains(d)) { skipped++; continue; }
            targets.add(d);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recipients", targets.size());
        out.put("skipped", skipped);
        out.put("optedOut", optedOut.size());
        out.put("costInr", Math.round(targets.size() * MARKETING_COST_INR * 100) / 100.0);
        if (dryRun || targets.isEmpty()) return out;

        String broadcastId = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + Integer.toHexString(new Random().nextInt(0xffff));
        Map<String, String> names = personalised ? firstNames(targets) : Map.of();
        String lang = "bn".equals(language) ? "bn" : "en";
        List<String> list = new ArrayList<>(targets);
        sender.submit(() -> {
            for (String phone : list) {
                sendOne(broadcastId, phone, template, lang, personalised
                        ? names.getOrDefault(phone, "bn".equals(lang) ? "বন্ধু" : "there") : null);
                try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
            log.info("[WhatsApp] broadcast {} done ({} recipients)", broadcastId, list.size());
        });
        out.put("broadcastId", broadcastId);
        return out;
    }

    private void sendOne(String broadcastId, String phone, String template, String lang, String name) {
        LocalDateTime now = LocalDateTime.now();
        try {
            ObjectNode req = mapper.createObjectNode();
            req.put("messaging_product", "whatsapp");
            req.put("to", "91" + phone);
            req.put("type", "template");
            ObjectNode t = req.putObject("template");
            t.put("name", template);
            t.putObject("language").put("code", lang);
            ArrayNode comps = t.putArray("components");
            if (name != null) {
                ObjectNode body = comps.addObject().put("type", "body");
                body.putArray("parameters").addObject().put("type", "text").put("text", name);
            }
            JsonNode res = post("/" + phoneNumberId + "/messages", req);
            String wamid = res.path("messages").path(0).path("id").asText(null);
            jdbc.update("INSERT INTO whatsapp_messages (broadcast_id, phone, template, wamid, status, created_at, updated_at) "
                    + "VALUES (?,?,?,?,?,?,?)", broadcastId, phone, template, wamid, "SENT", now, now);
        } catch (Exception e) {
            String err = e.getMessage() == null ? e.toString() : e.getMessage();
            log.warn("[WhatsApp] send to {} failed: {}", phone, err);
            jdbc.update("INSERT INTO whatsapp_messages (broadcast_id, phone, template, status, error, created_at, updated_at) "
                    + "VALUES (?,?,?,?,?,?,?)", broadcastId, phone, template, "FAILED",
                    err.length() > 500 ? err.substring(0, 500) : err, now, now);
        }
    }

    /** Recent broadcasts with per-status counts. */
    public List<Map<String, Object>> broadcasts() {
        return jdbc.queryForList("""
                SELECT broadcast_id AS id, MIN(template) AS template, MIN(created_at) AS sentAt, COUNT(*) AS total,
                       SUM(status = 'SENT') AS sent, SUM(status = 'DELIVERED') AS delivered,
                       SUM(status = 'READ') AS readCount, SUM(status = 'FAILED') AS failed
                FROM whatsapp_messages GROUP BY broadcast_id ORDER BY MIN(created_at) DESC LIMIT 20""");
    }

    /** First name per phone: logged-in profile name, else the latest order name. */
    private Map<String, String> firstNames(Collection<String> phones) {
        Map<String, String> names = new HashMap<>();
        jdbc.query("SELECT mobile_number, customer_name FROM orders WHERE customer_name IS NOT NULL "
                + "AND customer_name <> '' ORDER BY order_date", rs -> {
            names.put(rs.getString(1), rs.getString(2));
        });
        jdbc.query("SELECT phone, name FROM customers WHERE name IS NOT NULL AND name <> ''", rs -> {
            names.put(rs.getString(1), rs.getString(2));
        });
        Map<String, String> out = new HashMap<>();
        for (String p : phones) {
            String n = names.get(p);
            if (n == null) continue;
            String first = n.strip().split("\\s+")[0];
            if (first.length() >= 2 && !first.matches(".*\\d.*")) {
                out.put(p, first.substring(0, 1).toUpperCase() + first.substring(1));
            }
        }
        return out;
    }

    // ── Webhook ────────────────────────────────────────────────────────────

    public String verifyHandshake(String mode, String token, String challenge) {
        if ("subscribe".equals(mode) && !verifyToken.isBlank() && verifyToken.equals(token)) return challenge;
        return null;
    }

    public boolean signatureValid(String body, String header) {
        if (appSecret.isBlank()) return true; // not configured: accept (token-protected setup only)
        if (header == null || !header.startsWith("sha256=")) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), header.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    /** Delivery statuses → whatsapp_messages; STOP / START replies → opt-out list. */
    public void handleWebhook(String body) throws Exception {
        JsonNode root = mapper.readTree(body);
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                JsonNode v = change.path("value");
                for (JsonNode s : v.path("statuses")) {
                    String status = s.path("status").asText("").toUpperCase(Locale.ROOT);
                    if (!Set.of("SENT", "DELIVERED", "READ", "FAILED").contains(status)) continue;
                    String err = s.path("errors").path(0).path("title").asText(null);
                    // Never move backwards (READ can arrive before DELIVERED).
                    jdbc.update("UPDATE whatsapp_messages SET status = ?, error = COALESCE(?, error), updated_at = ? "
                                    + "WHERE wamid = ? AND NOT (status = 'READ' AND ? IN ('SENT','DELIVERED')) "
                                    + "AND NOT (status = 'DELIVERED' AND ? = 'SENT')",
                            status, err, LocalDateTime.now(), s.path("id").asText(), status, status);
                }
                for (JsonNode m : v.path("messages")) {
                    String from = m.path("from").asText("").replaceAll("\\D", "");
                    if (from.length() == 12 && from.startsWith("91")) from = from.substring(2);
                    String text = m.path("text").path("body").asText(m.path("button").path("text").asText(""))
                            .strip().toUpperCase(Locale.ROOT);
                    if (Set.of("STOP", "STOP OFFERS", "UNSUBSCRIBE", "বন্ধ").contains(text)) {
                        jdbc.update("INSERT IGNORE INTO whatsapp_optouts (phone, created_at) VALUES (?, ?)",
                                from, LocalDateTime.now());
                        log.info("[WhatsApp] {} opted out", from);
                    } else if ("START".equals(text)) {
                        jdbc.update("DELETE FROM whatsapp_optouts WHERE phone = ?", from);
                    }
                }
            }
        }
    }

    // ── Graph API ──────────────────────────────────────────────────────────

    private void requireConfigured() {
        if (!configured()) throw new IllegalStateException("WhatsApp is not connected yet");
    }

    private JsonNode get(String path) throws Exception { return send("GET", path, null); }

    private JsonNode post(String path, JsonNode body) throws Exception { return send("POST", path, body); }

    private JsonNode send(String method, String path, JsonNode body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("https://graph.facebook.com/" + graphVersion + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token);
        if (body != null) {
            b.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode json = res.body() == null || res.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(res.body());
        if (res.statusCode() >= 300) {
            JsonNode e = json.path("error");
            String msg = e.path("error_user_msg").asText(e.path("message").asText("HTTP " + res.statusCode()));
            throw new IllegalStateException(msg);
        }
        return json;
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
