package com.swadmahal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.OptionalDouble;

/**
 * Shortest road distance between two points, from an OSRM routing server.
 * Asks for alternative routes and takes the shortest by distance (OSRM's
 * main route is the fastest, which isn't always the shortest).
 */
@Slf4j
@Service
public class RoadDistanceService {

    private static final Duration TIMEOUT = Duration.ofSeconds(4);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${routing.osrm-url:https://router.project-osrm.org}")
    private String osrmUrl;

    /** Recent answers, keyed by both points rounded to ~10 m — the menu and checkout ask for the same address a lot. */
    private final java.util.Map<String, Double> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int CACHE_LIMIT = 5000;

    /** Road distance in km, or empty if the routing server is unreachable or finds no route. */
    public OptionalDouble shortestKm(double fromLat, double fromLng, double toLat, double toLng) {
        String key = String.format(Locale.ROOT, "%.4f,%.4f;%.4f,%.4f", fromLat, fromLng, toLat, toLng);
        Double cached = cache.get(key);
        if (cached != null) return OptionalDouble.of(cached);
        OptionalDouble km = lookup(fromLat, fromLng, toLat, toLng);
        if (km.isPresent()) {
            if (cache.size() >= CACHE_LIMIT) cache.clear();
            cache.put(key, km.getAsDouble());
        }
        return km;
    }

    private OptionalDouble lookup(double fromLat, double fromLng, double toLat, double toLng) {
        String url = String.format(Locale.ROOT,
                "%s/route/v1/driving/%f,%f;%f,%f?overview=false&alternatives=3",
                osrmUrl, fromLng, fromLat, toLng, toLat);
        try {
            HttpResponse<String> res = http.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return shortestKm(mapper.readTree(res.body()));
        } catch (Exception e) {
            log.warn("[Routing] Road distance lookup failed: {}", e.getMessage());
            return OptionalDouble.empty();
        }
    }

    static OptionalDouble shortestKm(JsonNode body) {
        if (!"Ok".equals(body.path("code").asText())) return OptionalDouble.empty();
        double best = Double.MAX_VALUE;
        for (JsonNode route : body.path("routes")) {
            best = Math.min(best, route.path("distance").asDouble(Double.MAX_VALUE));
        }
        return best == Double.MAX_VALUE ? OptionalDouble.empty()
                : OptionalDouble.of(Math.round(best / 100) / 10.0);
    }
}
