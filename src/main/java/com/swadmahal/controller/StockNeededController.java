package com.swadmahal.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.model.StockNeeded;
import com.swadmahal.repository.StockNeededRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/stock/needed")
@RequiredArgsConstructor
@Slf4j
public class StockNeededController {

    private final StockNeededRepository repo;
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Save / append to today's stock-needed list.
     * POST /v1/stock/needed
     * Body: { "itemNames": ["দুধ", "চীজ"], "notedBy": "staff" }
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> save(@RequestBody Map<String, Object> body) throws Exception {
        @SuppressWarnings("unchecked")
        List<String> newNames = (List<String>) body.get("itemNames");
        String notedBy = body.getOrDefault("notedBy", "staff").toString();

        LocalDate today = LocalDate.now();

        // Fetch all existing rows for today (may be multiple from before upsert was in place)
        List<StockNeeded> existing = repo.findAllByEntryDateOrderByCreatedAtAsc(today);

        StockNeeded entry;
        if (existing.isEmpty()) {
            entry = new StockNeeded();
            entry.setEntryDate(today);
            entry.setNotedBy(notedBy);
            entry.setItemNames("");
            entry.setItemCount(0);
            entry.setReceivedItems("{}");
        } else {
            // Merge all old rows into the first one, delete the rest
            entry = existing.get(0);
            Map<String, String> mergedReceived = parseReceived(entry.getReceivedItems());
            List<String> mergedNames = entry.getItemNames().isBlank()
                    ? new ArrayList<>()
                    : new ArrayList<>(List.of(entry.getItemNames().split(",")));
            for (int i = 1; i < existing.size(); i++) {
                StockNeeded old = existing.get(i);
                for (String n : old.getItemNames().split(",")) {
                    if (!n.isBlank() && !mergedNames.contains(n.trim())) mergedNames.add(n.trim());
                }
                mergedReceived.putAll(parseReceived(old.getReceivedItems()));
                repo.delete(old);
            }
            entry.setItemNames(String.join(",", mergedNames));
            entry.setReceivedItems(mapper.writeValueAsString(mergedReceived));
        }

        // Now add the new item names
        List<String> names = entry.getItemNames().isBlank()
                ? new ArrayList<>()
                : new ArrayList<>(List.of(entry.getItemNames().split(",")));
        for (String name : newNames) {
            if (!names.contains(name)) names.add(name);
        }
        entry.setItemNames(String.join(",", names));
        entry.setItemCount(names.size());

        StockNeeded saved = repo.save(entry);
        log.info("[StockNeeded] Upserted {} items for {}", names.size(), today);
        return ResponseEntity.ok(toResponse(saved));
    }

    /**
     * Mark an item as received at the restaurant — records the exact timestamp.
     * POST /v1/stock/needed/{id}/receive
     * Body: { "itemName": "দুধ" }
     */
    @PostMapping("/{id}/receive")
    public ResponseEntity<Map<String, Object>> receive(@PathVariable Long id,
                                                       @RequestBody Map<String, String> body) throws Exception {
        String itemName = body.get("itemName");
        StockNeeded entry = repo.findById(id)
                .orElseThrow(() -> new RuntimeException("Entry not found: " + id));

        Map<String, String> received = parseReceived(entry.getReceivedItems());
        if (!received.containsKey(itemName)) {
            received.put(itemName, LocalDateTime.now().toString());
            entry.setReceivedItems(mapper.writeValueAsString(received));
            repo.save(entry);
            log.info("[StockNeeded] Received '{}' at {} for entry {}", itemName, LocalDateTime.now(), id);
        }
        return ResponseEntity.ok(toResponse(entry));
    }

    /**
     * Get all stock-needed history, newest first.
     * GET /v1/stock/needed
     */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> getAll() throws Exception {
        List<Map<String, Object>> result = new ArrayList<>();
        for (StockNeeded e : repo.findAllByOrderByEntryDateDescCreatedAtDesc()) {
            result.add(toResponse(e));
        }
        return ResponseEntity.ok(result);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Map<String, String> parseReceived(String json) throws Exception {
        if (json == null || json.isBlank() || json.equals("{}")) return new LinkedHashMap<>();
        // Handle legacy comma-separated format (migration safety)
        if (!json.trim().startsWith("{")) {
            Map<String, String> m = new LinkedHashMap<>();
            for (String name : json.split(",")) {
                if (!name.isBlank()) m.put(name.trim(), "");
            }
            return m;
        }
        return mapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {});
    }

    private Map<String, Object> toResponse(StockNeeded e) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("entryDate", e.getEntryDate().toString());
        m.put("itemNames", e.getItemNames());
        m.put("itemCount", e.getItemCount());
        m.put("notedBy", e.getNotedBy());
        m.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().toString() : "");
        // receivedItems: map of {name -> receivedAt}
        m.put("receivedItems", parseReceived(e.getReceivedItems()));
        return m;
    }
}
