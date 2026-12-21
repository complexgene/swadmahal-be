package com.swadmahal.controller;

import com.swadmahal.service.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * WhatsApp broadcasts for the partner app's Reach tab, plus Meta's webhook.
 *
 * GET    /v1/whatsapp/status               connection + templates
 * POST   /v1/whatsapp/templates            {message, language} → submit for approval
 * DELETE /v1/whatsapp/templates/{name}
 * POST   /v1/whatsapp/broadcast            {phones[], template, language, personalised, dryRun}
 * GET    /v1/whatsapp/broadcasts           recent sends with delivered/read counts
 * GET    /v1/whatsapp/webhook              Meta verification handshake
 * POST   /v1/whatsapp/webhook              delivery statuses + STOP replies
 */
@Slf4j
@RestController
@RequestMapping("/whatsapp")
@RequiredArgsConstructor
public class WhatsAppController {

    private final WhatsAppService whatsApp;

    @GetMapping("/status")
    public Map<String, Object> status() {
        return whatsApp.status();
    }

    @PostMapping("/templates")
    public ResponseEntity<?> createTemplate(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(whatsApp.createTemplate((String) body.get("message"), (String) body.get("language")));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @DeleteMapping("/templates/{name}")
    public ResponseEntity<?> deleteTemplate(@PathVariable String name) {
        try {
            whatsApp.deleteTemplate(name);
            return ResponseEntity.ok(Map.of("deleted", name));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @PostMapping("/broadcast")
    public ResponseEntity<?> broadcast(@RequestBody Map<String, Object> body) {
        try {
            @SuppressWarnings("unchecked")
            List<String> phones = (List<String>) body.getOrDefault("phones", List.of());
            return ResponseEntity.ok(whatsApp.broadcast(phones, (String) body.get("template"),
                    (String) body.get("language"), !Boolean.FALSE.equals(body.get("personalised")),
                    Boolean.TRUE.equals(body.get("dryRun"))));
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @GetMapping("/broadcasts")
    public List<Map<String, Object>> broadcasts() {
        return whatsApp.broadcasts();
    }

    @GetMapping("/webhook")
    public ResponseEntity<String> verify(@RequestParam(name = "hub.mode", required = false) String mode,
                                         @RequestParam(name = "hub.verify_token", required = false) String token,
                                         @RequestParam(name = "hub.challenge", required = false) String challenge) {
        String ok = whatsApp.verifyHandshake(mode, token, challenge);
        return ok != null ? ResponseEntity.ok(ok) : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @PostMapping("/webhook")
    public ResponseEntity<Void> webhook(@RequestBody String body,
                                        @RequestHeader(name = "X-Hub-Signature-256", required = false) String sig) {
        if (!whatsApp.signatureValid(body, sig)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        try {
            whatsApp.handleWebhook(body);
        } catch (Exception e) {
            log.warn("[WhatsApp] webhook parse failed: {}", e.getMessage());
        }
        return ResponseEntity.ok().build(); // always 200 so Meta doesn't retry forever
    }
}
