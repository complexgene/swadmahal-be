package com.swadmahal.controller;

import com.swadmahal.service.OutletBrandService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Outlets (brands) in the app.
 *
 * GET   /v1/outlets            live outlets (customer app); ?all=true for the partner app,
 *                              with item counts
 * POST  /v1/outlets            {name, tagline?, vegOnly?}  — created hidden
 * PATCH /v1/outlets/{id}       {name?, tagline?, logo?, vegOnly?, active?, sortOrder?}
 */
@RestController
@RequestMapping("/outlets")
@RequiredArgsConstructor
public class OutletBrandController {

    private final OutletBrandService outlets;
    private final JdbcTemplate jdbc;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "false") boolean all) {
        Map<String, Integer> counts = new HashMap<>();
        if (all) {
            jdbc.query("SELECT COALESCE(outlet_id, 'swadmahal') o, COUNT(*) n FROM menu_items WHERE active = 1 GROUP BY o",
                    rs -> { counts.put(rs.getString(1), rs.getInt(2)); });
        }
        List<Map<String, Object>> out = new ArrayList<>();
        Double kitchen = outlets.kitchenRating();
        for (OutletBrandService.Outlet o : all ? outlets.all() : outlets.active()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.id());
            m.put("name", o.name());
            m.put("tagline", o.tagline());
            m.put("logo", o.logo());
            m.put("vegOnly", o.vegOnly());
            m.put("active", o.active());
            m.put("sortOrder", o.sortOrder());
            m.put("rating", OutletBrandService.shownRating(o, kitchen)); // what customers see; null = none
            m.put("fssaiLicense", o.fssaiLicense());
            m.put("legalName", o.legalName());
            m.put("legalAddress", o.legalAddress());
            if (all) {
                m.put("ratingMode", o.ratingMode());
                m.put("ratingValue", o.ratingValue());
                m.put("kitchenRating", kitchen);
            }
            if (all) m.put("itemCount", counts.getOrDefault(o.id(), 0));
            out.add(m);
        }
        return out;
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(outlets.create((String) body.get("name"), (String) body.get("tagline"),
                    Boolean.TRUE.equals(body.get("vegOnly"))));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable String id, @RequestBody Map<String, Object> body) {
        try {
            outlets.update(id, body);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }
}
