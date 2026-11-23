package com.swadmahal.controller;

import com.swadmahal.service.OrderTrailService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Partner app → Kitchen → Audit: find an order and see everything that happened to it. */
@RestController
@RequestMapping("/audit/orders")
@RequiredArgsConstructor
public class OrderAuditController {

    private final OrderTrailService trailService;

    /** GET /v1/audit/orders?q=4FA5 (order id, phone or name) or ?date=2026-11-23 (blank q = that day, default today). */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(trailService.search(q, date));
    }

    /** GET /v1/audit/orders/{orderId}/trail */
    @GetMapping("/{orderId}/trail")
    public ResponseEntity<?> trail(@PathVariable String orderId) {
        try {
            return ResponseEntity.ok(trailService.trail(orderId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }
}
