package com.swadmahal.controller;

import com.swadmahal.dto.*;
import com.swadmahal.service.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

import static org.springframework.http.HttpStatus.CREATED;

@RestController
@RequestMapping("/stock")
@RequiredArgsConstructor
public class StockController {

    private final StockService stockService;

    /** GET /v1/stock/items — all active items */
    @GetMapping("/items")
    public ResponseEntity<List<StockItemResponse>> getItems() {
        return ResponseEntity.ok(stockService.getAllItems());
    }

    /** POST /v1/stock/items — create a new stock item */
    @PostMapping("/items")
    public ResponseEntity<StockItemResponse> createItem(@RequestBody StockItemRequest req) {
        return ResponseEntity.status(CREATED).body(stockService.createItem(req));
    }

    /** PUT /v1/stock/items/{id} — update an existing stock item */
    @PutMapping("/items/{id}")
    public ResponseEntity<StockItemResponse> updateItem(@PathVariable Long id,
                                                        @RequestBody StockItemRequest req) {
        return ResponseEntity.ok(stockService.updateItem(id, req));
    }

    /** DELETE /v1/stock/items/{id} — soft-delete a stock item */
    @DeleteMapping("/items/{id}")
    public ResponseEntity<Void> deleteItem(@PathVariable Long id) {
        stockService.deleteItem(id);
        return ResponseEntity.noContent().build();
    }

    /** POST /v1/stock/entry — submit daily stock quantities */
    @PostMapping("/entry")
    public ResponseEntity<List<StockLogResponse>> submitEntry(@RequestBody StockEntryRequest req) {
        return ResponseEntity.ok(stockService.submitEntry(req));
    }

    /** GET /v1/stock/logs?date=2026-05-02 — entries for a specific date (defaults to today) */
    @GetMapping("/logs")
    public ResponseEntity<List<StockLogResponse>> getLogs(
            @RequestParam(required = false) String date) {
        LocalDate d = date != null ? LocalDate.parse(date) : LocalDate.now();
        return ResponseEntity.ok(stockService.getLogsForDate(d));
    }

    /** GET /v1/stock/latest — most recent entry for each stock item */
    @GetMapping("/latest")
    public ResponseEntity<List<StockLogResponse>> getLatest() {
        return ResponseEntity.ok(stockService.getLatestPerItem());
    }

    /** GET /v1/stock/dates — all dates that have entries, newest first */
    @GetMapping("/dates")
    public ResponseEntity<List<String>> getDates() {
        return ResponseEntity.ok(stockService.getAvailableDates());
    }

    /** POST /v1/stock/sales — upsert daily sales revenue (EOD entry) */
    @PostMapping("/sales")
    public ResponseEntity<SalesResponse> upsertSales(@RequestBody SalesRequest req) {
        return ResponseEntity.ok(stockService.upsertSales(req));
    }

    /** GET /v1/stock/sales?month=2026-05 — all sales entries for a month */
    @GetMapping("/sales")
    public ResponseEntity<List<SalesResponse>> getSales(
            @RequestParam(defaultValue = "") String month) {
        int year, mon;
        if (month.isBlank()) {
            year = java.time.LocalDate.now().getYear();
            mon  = java.time.LocalDate.now().getMonthValue();
        } else {
            String[] parts = month.split("-");
            year = Integer.parseInt(parts[0]);
            mon  = Integer.parseInt(parts[1]);
        }
        return ResponseEntity.ok(stockService.getSalesForMonth(year, mon));
    }

    /** GET /v1/stock/report?month=2026-05 — daily purchase + revenue report for a month */
    @GetMapping("/report")
    public ResponseEntity<List<DailyReportRow>> getMonthlyReport(
            @RequestParam(defaultValue = "") String month) {
        int year, mon;
        if (month.isBlank()) {
            year = java.time.LocalDate.now().getYear();
            mon  = java.time.LocalDate.now().getMonthValue();
        } else {
            String[] parts = month.split("-");
            year = Integer.parseInt(parts[0]);
            mon  = Integer.parseInt(parts[1]);
        }
        return ResponseEntity.ok(stockService.getMonthlyReport(year, mon));
    }
}
