package com.swadmahal.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Talks to the Python promo brain (localhost:8090), which decides each
 * customer's AI offer per outlet and learns from the results. Short
 * timeouts: if the brain is down, customers just see the public offers.
 */
@Slf4j
@Component
public class PromoBrainClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String base;
    private final String key;

    public PromoBrainClient(@Value("${promo.brain.url:http://127.0.0.1:8090}") String base,
                            @Value("${promo.brain.key:}") String key) {
        this.base = base;
        this.key = key;
    }

    public record Reply(int status, String body) {}

    /** Today's offers for [phone] at [outlets], or null when the brain is off or unreachable. */
    public Map<String, Object> decide(String phone, List<String> outlets) {
        try {
            Reply r = call("POST", "/decide", json.writeValueAsString(Map.of("phone", phone, "outlets", outlets)),
                    Duration.ofMillis(1500));
            return r.status() == 200 ? json.readValue(r.body(), new TypeReference<>() {}) : null;
        } catch (Exception e) {
            log.warn("[PromoBrain] decide failed: {}", e.toString());
            return null;
        }
    }

    /** First-order offer per outlet for people not signed in, or null. */
    public Map<String, Object> welcome(String platform) {
        try {
            String q = "ios".equalsIgnoreCase(platform) ? "?platform=ios" : "";
            Reply r = call("GET", "/welcome" + q, null, Duration.ofMillis(1500));
            return r.status() == 200 ? json.readValue(r.body(), new TypeReference<>() {}) : null;
        } catch (Exception e) {
            log.warn("[PromoBrain] welcome failed: {}", e.toString());
            return null;
        }
    }

    public Reply call(String method, String path, String body, Duration timeout) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout)
                .header("Content-Type", "application/json");
        if (!key.isBlank()) b.header("X-Brain-Key", key);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(res.statusCode(), res.body());
    }
}
