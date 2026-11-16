package com.swadmahal.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.model.StockItem;
import com.swadmahal.model.StockNeeded;
import com.swadmahal.repository.StockItemRepository;
import com.swadmahal.repository.StockNeededRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/stock/needed")
@RequiredArgsConstructor
@Slf4j
public class StockNeededController {

    private final StockNeededRepository repo;
    private final StockItemRepository stockItemRepo;
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Save / append to today's stock-needed list.
     * POST /v1/stock/needed
     * Body: { "items": [{"name": "দুধ", "quantity": 2}, ...], "notedBy": "staff" }
     * (Also accepts legacy { "itemNames": ["দুধ","চীজ"] } with quantity defaulting to 1.)
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> save(@RequestBody Map<String, Object> body) throws Exception {
        Map<String, String> newItems = extractItems(body);
        String notedBy = body.getOrDefault("notedBy", "staff").toString();

        LocalDate today = LocalDate.now();
        carryForwardUnreceived(today);

        List<StockNeeded> existing = repo.findAllByEntryDateOrderByCreatedAtAsc(today);

        StockNeeded entry;
        if (existing.isEmpty()) {
            entry = new StockNeeded();
            entry.setEntryDate(today);
            entry.setNotedBy(notedBy);
            entry.setItemNames("{}");
            entry.setItemCount(0);
            entry.setReceivedItems("{}");
        } else {
            // Merge all old rows into the first one, delete the rest
            entry = existing.get(0);
            Map<String, String> mergedReceived = parseReceived(entry.getReceivedItems());
            Map<String, String> mergedItems = new LinkedHashMap<>(parseItems(entry.getItemNames()));
            for (int i = 1; i < existing.size(); i++) {
                StockNeeded old = existing.get(i);
                mergedItems.putAll(parseItems(old.getItemNames()));
                mergedReceived.putAll(parseReceived(old.getReceivedItems()));
                repo.delete(old);
            }
            entry.setItemNames(mapper.writeValueAsString(mergedItems));
            entry.setReceivedItems(mapper.writeValueAsString(mergedReceived));
        }

        // Merge in the newly requested items — a re-added item overwrites its
        // previous free-text quantity rather than being summed (can't add "500g" + "2kg").
        Map<String, String> items = new LinkedHashMap<>(parseItems(entry.getItemNames()));
        items.putAll(newItems);
        entry.setItemNames(mapper.writeValueAsString(items));
        entry.setItemCount(items.size());

        StockNeeded saved = repo.save(entry);
        log.info("[StockNeeded] Upserted {} items for {}", items.size(), today);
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
     * Get all stock-needed history, newest first. Rolls forward any items
     * still unreceived from before today into today's entry first, so the
     * list reflects the carry-forward even if nobody opened the app exactly
     * at midnight.
     * GET /v1/stock/needed
     */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> getAll() throws Exception {
        carryForwardUnreceived(LocalDate.now());
        List<Map<String, Object>> result = new ArrayList<>();
        for (StockNeeded e : repo.findAllByOrderByEntryDateDescCreatedAtDesc()) {
            result.add(toResponse(e));
        }
        return ResponseEntity.ok(result);
    }

    // ── Carry-forward ───────────────────────────────────────────────────────

    /**
     * Moves any item not yet marked received from a PAST date's entry into
     * today's entry, removing it from the old entry. Items already received
     * stay on their original date (that's real history). Safe to call
     * repeatedly — only acts on dates strictly before today, and today's
     * entry is left untouched by this pass (a later merge handles that).
     */
    private void carryForwardUnreceived(LocalDate today) throws Exception {
        List<StockNeeded> all = repo.findAllByOrderByEntryDateDescCreatedAtDesc();
        Map<String, String> toCarry = new LinkedHashMap<>();

        for (StockNeeded e : all) {
            if (!e.getEntryDate().isBefore(today)) continue; // only past dates
            Map<String, String> items = new LinkedHashMap<>(parseItems(e.getItemNames()));
            Map<String, String> received = parseReceived(e.getReceivedItems());
            if (items.isEmpty()) continue;

            List<String> pending = new ArrayList<>();
            for (String name : items.keySet()) {
                if (!received.containsKey(name)) pending.add(name);
            }
            if (pending.isEmpty()) continue;

            for (String name : pending) {
                toCarry.put(name, items.get(name));
                items.remove(name);
            }
            e.setItemNames(mapper.writeValueAsString(items));
            e.setItemCount(items.size());
            repo.save(e);
        }

        if (toCarry.isEmpty()) return;

        List<StockNeeded> todays = repo.findAllByEntryDateOrderByCreatedAtAsc(today);
        StockNeeded todayEntry;
        if (todays.isEmpty()) {
            todayEntry = new StockNeeded();
            todayEntry.setEntryDate(today);
            todayEntry.setNotedBy("carried-forward");
            todayEntry.setItemNames("{}");
            todayEntry.setItemCount(0);
            todayEntry.setReceivedItems("{}");
        } else {
            todayEntry = todays.get(0);
        }
        Map<String, String> todayItems = new LinkedHashMap<>(parseItems(todayEntry.getItemNames()));
        // Carried-forward quantity wins only if today's entry doesn't already have its own value for the item.
        for (Map.Entry<String, String> e : toCarry.entrySet()) {
            todayItems.putIfAbsent(e.getKey(), e.getValue());
        }
        todayEntry.setItemNames(mapper.writeValueAsString(todayItems));
        todayEntry.setItemCount(todayItems.size());
        repo.save(todayEntry);
        log.info("[StockNeeded] Carried forward {} unreceived item(s) to {}", toCarry.size(), today);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, String> extractItems(Map<String, Object> body) {
        Map<String, String> result = new LinkedHashMap<>();
        if (body.get("items") instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> m = (Map<String, Object>) o;
                String name = String.valueOf(m.get("name"));
                String qty = m.get("quantity") != null ? m.get("quantity").toString() : "1";
                if (!name.isBlank()) result.put(name, qty);
            }
        } else if (body.get("itemNames") instanceof List<?> list) {
            // Legacy clients sending plain name list — default quantity "1"
            for (Object o : list) {
                String name = String.valueOf(o);
                if (!name.isBlank()) result.put(name, "1");
            }
        }
        return result;
    }

    /**
     * Parses the item_names column, which may be legacy CSV, the brief
     * numeric-quantity JSON format shipped in v1.0.14 ({name: 1.0}), or the
     * current free-text format ({name: "500g"}).
     */
    private Map<String, String> parseItems(String raw) throws Exception {
        if (raw == null || raw.isBlank() || raw.equals("{}")) return new LinkedHashMap<>();
        if (!raw.trim().startsWith("{")) {
            // Legacy comma-separated names, quantity unknown — default to "1"
            Map<String, String> m = new LinkedHashMap<>();
            for (String name : raw.split(",")) {
                if (!name.isBlank()) m.put(name.trim(), "1");
            }
            return m;
        }
        Map<String, Object> raw2 = mapper.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {});
        Map<String, String> m = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw2.entrySet()) {
            m.put(e.getKey(), e.getValue() == null ? "1" : e.getValue().toString());
        }
        return m;
    }

    private Map<String, String> parseReceived(String json) throws Exception {
        if (json == null || json.isBlank() || json.equals("{}")) return new LinkedHashMap<>();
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
        Map<String, String> items = parseItems(e.getItemNames());

        // Look up unit price for each item purely as a reference figure for
        // staff (no total is computed server- or client-side). Matched by
        // exact name; items with no matching stock catalog entry (or no
        // price set) get a null price.
        Map<String, StockItem> byName = new HashMap<>();
        for (StockItem si : stockItemRepo.findAll()) {
            byName.putIfAbsent(si.getName(), si);
        }

        List<Map<String, Object>> itemList = new ArrayList<>();
        for (Map.Entry<String, String> entry : items.entrySet()) {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("name", entry.getKey());
            im.put("quantity", entry.getValue());
            StockItem match = byName.get(entry.getKey());
            im.put("unit", match != null ? match.getUnit() : null);
            im.put("unitPrice", match != null ? match.getUnitPrice() : null);
            itemList.add(im);
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("entryDate", e.getEntryDate().toString());
        m.put("itemNames", String.join(",", items.keySet())); // kept for any old client still reading this field
        m.put("items", itemList);
        m.put("itemCount", e.getItemCount());
        m.put("notedBy", e.getNotedBy());
        m.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().toString() : "");
        m.put("receivedItems", parseReceived(e.getReceivedItems()));
        return m;
    }
}
