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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Named villages/towns near a point, from a Photon (OpenStreetMap) geocoder.
 * Used to tell an out-of-range customer the closest place we deliver to.
 * Plain reverse geocoding only returns the block name in rural Hooghly, so
 * this asks for place nodes (village, town, …) instead.
 */
@Slf4j
@Service
public class PlaceNameService {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final int CACHE_LIMIT = 2000;
    private static final String[] PLACE_TAGS =
            {"place:town", "place:city", "place:suburb", "place:village", "place:hamlet"};

    public record Place(String name, double latitude, double longitude) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, List<Place>> cache = new ConcurrentHashMap<>();

    @Value("${geocoding.photon-url:https://photon.komoot.io}")
    private String photonUrl;

    /** Places within radiusKm of the point; empty if the geocoder is unreachable. */
    public List<Place> placesNear(double lat, double lng, double radiusKm) {
        String key = String.format(Locale.ROOT, "%.3f,%.3f,%.0f", lat, lng, radiusKm);
        List<Place> cached = cache.get(key);
        if (cached != null) return cached;

        StringBuilder url = new StringBuilder(String.format(Locale.ROOT,
                "%s/reverse?lat=%f&lon=%f&radius=%.0f&limit=15&lang=en",
                photonUrl, lat, lng, radiusKm));
        for (String tag : PLACE_TAGS) url.append("&osm_tag=").append(tag);
        try {
            HttpResponse<String> res = http.send(
                    HttpRequest.newBuilder(URI.create(url.toString())).timeout(TIMEOUT)
                            .header("User-Agent", "swadmahal-backend/1.0 (https://sastabazaarcafe.in)")
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("[Geocoding] Photon returned HTTP {}", res.statusCode());
                return List.of();
            }
            List<Place> places = parse(mapper.readTree(res.body()));
            if (cache.size() >= CACHE_LIMIT) cache.clear();
            cache.put(key, places);
            return places;
        } catch (Exception e) {
            log.warn("[Geocoding] Place lookup failed: {}", e.getMessage());
            return List.of();
        }
    }

    static List<Place> parse(JsonNode body) {
        List<Place> places = new ArrayList<>();
        for (JsonNode f : body.path("features")) {
            String name = f.path("properties").path("name").asText("");
            JsonNode coords = f.path("geometry").path("coordinates");
            if (name.isBlank() || coords.size() < 2) continue;
            places.add(new Place(name, coords.get(1).asDouble(), coords.get(0).asDouble()));
        }
        return places;
    }
}
