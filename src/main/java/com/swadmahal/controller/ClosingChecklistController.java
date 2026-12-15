package com.swadmahal.controller;

import com.swadmahal.service.ClosingChecklistService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Partner app closing checklist.
 *   GET    /v1/closing-tasks                 → { enabled, reminderTime, due, done, total, tasks[] }
 *   POST   /v1/closing-tasks       {name}    → add a task
 *   DELETE /v1/closing-tasks/{id}            → remove a task
 *   POST   /v1/closing-tasks/{id}/check      → tick for tonight
 *   DELETE /v1/closing-tasks/{id}/check      → untick
 *   PATCH  /v1/closing-tasks/settings {enabled, reminderTime "HH:mm"}
 */
@RestController
@RequestMapping("/closing-tasks")
@RequiredArgsConstructor
public class ClosingChecklistController {

    private final ClosingChecklistService service;

    @GetMapping
    public ResponseEntity<Map<String, Object>> state() {
        return ResponseEntity.ok(service.state());
    }

    @PostMapping
    public ResponseEntity<?> add(@RequestBody Map<String, String> body) {
        String name = body.get("name");
        if (name == null || name.isBlank()) return ResponseEntity.badRequest().body(Map.of("error", "name required"));
        service.add(name);
        return ResponseEntity.ok(service.state());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> remove(@PathVariable Long id) {
        service.remove(id);
        return ResponseEntity.ok(service.state());
    }

    @PostMapping("/{id}/check")
    public ResponseEntity<?> check(@PathVariable Long id) {
        try {
            service.setChecked(id, true);
            return ResponseEntity.ok(service.state());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}/check")
    public ResponseEntity<?> uncheck(@PathVariable Long id) {
        try {
            service.setChecked(id, false);
            return ResponseEntity.ok(service.state());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/settings")
    public ResponseEntity<?> settings(@RequestBody Map<String, Object> body) {
        try {
            Boolean enabled = body.get("enabled") == null ? null : Boolean.valueOf(body.get("enabled").toString());
            String time = body.get("reminderTime") == null ? null : body.get("reminderTime").toString();
            service.updateSettings(enabled, time);
            return ResponseEntity.ok(service.state());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "reminderTime must be HH:mm"));
        }
    }
}
