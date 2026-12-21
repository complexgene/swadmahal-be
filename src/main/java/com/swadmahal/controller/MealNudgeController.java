package com.swadmahal.controller;

import com.swadmahal.service.MealNudgeService;
import com.swadmahal.service.NotificationTrackingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Meal-time nudges (partner app Settings → Nudges) and notification tap tracking.
 *
 * GET    /v1/meal-nudges                       {enabled, slots[{…, messages[{…, sent30, opened30}]}]}
 * PATCH  /v1/meal-nudges                       {enabled}
 * PATCH  /v1/meal-nudges/slots/{key}           {time?, enabled?}
 * POST   /v1/meal-nudges/slots/{key}/messages  {title, body}
 * PATCH  /v1/meal-nudges/messages/{id}         {title?, body?, active?}
 * DELETE /v1/meal-nudges/messages/{id}
 * POST   /v1/meal-nudges/messages/{id}/test    {phone}
 * POST   /v1/meal-nudges/slots/{key}/send-now  sends this slot now (its share of customers)
 * GET    /v1/notifications/stats?days=14       sent → opened → ordered within 3h
 * POST   /v1/notifications/opened              {nid, phone?, visitorId?} from the customer app
 */
@RestController
@RequiredArgsConstructor
public class MealNudgeController {

    private final MealNudgeService nudges;
    private final NotificationTrackingService tracking;

    @GetMapping("/meal-nudges")
    public Map<String, Object> get() {
        Map<Long, long[]> stats = tracking.messageStats(30);
        List<MealNudgeService.Message> messages = nudges.messages();
        List<Map<String, Object>> slots = new ArrayList<>();
        for (MealNudgeService.Slot s : nudges.slots()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.key());
            m.put("label", s.label());
            m.put("time", s.time());
            m.put("enabled", s.enabled());
            List<Map<String, Object>> list = new ArrayList<>();
            for (MealNudgeService.Message msg : messages) {
                if (!msg.slot().equals(s.key())) continue;
                long[] st = stats.getOrDefault(msg.id(), new long[]{0, 0});
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("id", msg.id());
                mm.put("title", msg.title());
                mm.put("body", msg.body());
                mm.put("active", msg.active());
                mm.put("sent30", st[0]);
                mm.put("opened30", st[1]);
                list.add(mm);
            }
            m.put("messages", list);
            slots.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", nudges.enabled());
        out.put("slots", slots);
        return out;
    }

    @PatchMapping("/meal-nudges")
    public Map<String, Object> setEnabled(@RequestBody Map<String, Object> body) {
        nudges.setEnabled(Boolean.TRUE.equals(body.get("enabled")));
        return Map.of("enabled", nudges.enabled());
    }

    @PatchMapping("/meal-nudges/slots/{key}")
    public ResponseEntity<?> updateSlot(@PathVariable String key, @RequestBody Map<String, Object> body) {
        try {
            nudges.updateSlot(key, (String) body.get("time"), (Boolean) body.get("enabled"));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @PostMapping("/meal-nudges/slots/{key}/messages")
    public ResponseEntity<?> addMessage(@PathVariable String key, @RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(Map.of("id", nudges.addMessage(key, (String) body.get("title"), (String) body.get("body"))));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @PatchMapping("/meal-nudges/messages/{id}")
    public ResponseEntity<?> updateMessage(@PathVariable long id, @RequestBody Map<String, Object> body) {
        try {
            nudges.updateMessage(id, (String) body.get("title"), (String) body.get("body"), (Boolean) body.get("active"));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @DeleteMapping("/meal-nudges/messages/{id}")
    public Map<String, Object> deleteMessage(@PathVariable long id) {
        nudges.deleteMessage(id);
        return Map.of("ok", true);
    }

    @PostMapping("/meal-nudges/messages/{id}/test")
    public ResponseEntity<?> test(@PathVariable long id, @RequestBody Map<String, Object> body) {
        String phone = String.valueOf(body.getOrDefault("phone", "")).replaceAll("\\D", "");
        if (phone.length() == 12 && phone.startsWith("91")) phone = phone.substring(2);
        if (!phone.matches("[6-9]\\d{9}")) return ResponseEntity.badRequest().body(Map.of("error", "Enter a 10-digit number"));
        try {
            boolean sent = nudges.test(id, phone);
            return sent ? ResponseEntity.ok(Map.of("sent", true))
                    : ResponseEntity.badRequest().body(Map.of("error",
                    "That number has no customer app with notifications on"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/meal-nudges/slots/{key}/send-now")
    public ResponseEntity<?> sendNow(@PathVariable String key) {
        return nudges.slots().stream().filter(s -> s.key().equals(key)).findFirst()
                .<ResponseEntity<?>>map(s -> ResponseEntity.ok(nudges.run(s)))
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of("error", "Unknown slot")));
    }

    @GetMapping("/notifications/stats")
    public List<Map<String, Object>> stats(@RequestParam(defaultValue = "14") int days) {
        return tracking.stats(Math.max(1, Math.min(days, 90)));
    }

    @PostMapping("/notifications/opened")
    public Map<String, Object> opened(@RequestBody Map<String, Object> body) {
        long nid;
        try {
            nid = Long.parseLong(String.valueOf(body.get("nid")));
        } catch (NumberFormatException e) {
            return Map.of("ok", false);
        }
        String phone = body.get("phone") == null ? null : String.valueOf(body.get("phone")).replaceAll("\\D", "");
        if (phone != null && phone.length() == 12 && phone.startsWith("91")) phone = phone.substring(2);
        return Map.of("ok", tracking.opened(nid, phone, (String) body.get("visitorId")));
    }
}
