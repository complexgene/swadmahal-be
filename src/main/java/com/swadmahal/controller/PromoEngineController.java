package com.swadmahal.controller;

import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.PromoBrainClient;
import com.swadmahal.service.PromoEngineService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;

/**
 * GET /v1/promo-codes/outlet-offers — the offer banner for each outlet card
 * (AI pick per outlet for a logged-in customer, else the best public one).
 * /v1/promo-engine/** — partner app's "AI offers" screen, passed through to
 * the Python promo brain.
 */
@RestController
@RequiredArgsConstructor
public class PromoEngineController {

    private final PromoEngineService engine;
    private final PromoBrainClient brain;
    private final CustomerJwtService customerJwtService;

    @GetMapping("/promo-codes/outlet-offers")
    public Map<String, Object> outletOffers(@RequestHeader(value = "Authorization", required = false) String authorization,
                                            @RequestParam(value = "platform", required = false) String platform) {
        String phone = null;
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                phone = customerJwtService.validateAndGetPhone(authorization.substring(7));
            } catch (Exception ignored) {
                // expired login: show public offers
            }
        }
        return Map.of("offers", engine.outletOffers(phone, platform));
    }

    @RequestMapping(value = "/promo-engine/**", method = {RequestMethod.GET, RequestMethod.PATCH})
    public ResponseEntity<String> proxy(HttpServletRequest req, @RequestBody(required = false) String body) {
        String path = req.getRequestURI().substring(req.getRequestURI().indexOf("/promo-engine") + "/promo-engine".length());
        if (req.getQueryString() != null) path += "?" + req.getQueryString();
        try {
            PromoBrainClient.Reply r = brain.call(req.getMethod(), path.isEmpty() ? "/" : path, body, Duration.ofSeconds(20));
            return ResponseEntity.status(r.status()).contentType(MediaType.APPLICATION_JSON).body(r.body());
        } catch (Exception e) {
            return ResponseEntity.status(503).contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"AI offers service is not running\"}");
        }
    }
}
