package com.swadmahal.service;

import com.swadmahal.dto.*;
import com.swadmahal.model.DailySales;
import com.swadmahal.model.StockItem;
import com.swadmahal.model.StockLog;
import com.swadmahal.repository.DailySalesRepository;
import com.swadmahal.repository.StockItemRepository;
import com.swadmahal.repository.StockLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class StockService {

    private final StockItemRepository stockItemRepository;
    private final StockLogRepository stockLogRepository;
    private final DailySalesRepository dailySalesRepository;
    private final SmsService smsService;

    // ── Items ────────────────────────────────────────────────────────────────

    public List<StockItemResponse> getAllItems() {
        return stockItemRepository.findByActiveTrueOrderByNameAsc()
                .stream().map(StockItemResponse::from).collect(Collectors.toList());
    }

    @Transactional
    public StockItemResponse createItem(StockItemRequest req) {
        StockItem item = new StockItem();
        applyRequest(item, req);
        item.setActive(true);
        return StockItemResponse.from(stockItemRepository.save(item));
    }

    @Transactional
    public StockItemResponse updateItem(Long id, StockItemRequest req) {
        StockItem item = stockItemRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));
        applyRequest(item, req);
        return StockItemResponse.from(stockItemRepository.save(item));
    }

    @Transactional
    public void deleteItem(Long id) {
        StockItem item = stockItemRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));
        item.setActive(false);
        stockItemRepository.save(item);
    }

    private void applyRequest(StockItem item, StockItemRequest req) {
        item.setName(req.getName());
        item.setCategory(req.getCategory());
        item.setUnit(req.getUnit());
        item.setThresholdQuantity(req.getThresholdQuantity());
        item.setUnitPrice(req.getUnitPrice());
        item.setNotes(req.getNotes());
    }

    // ── Daily entry ──────────────────────────────────────────────────────────

    /**
     * Saves (or updates) a daily stock entry for each item.
     * Uses upsert logic: if an entry already exists for that item+date, it is overwritten.
     */
    @Transactional
    public List<StockLogResponse> submitEntry(StockEntryRequest req) {
        LocalDate date = req.getEntryDate() != null
                ? LocalDate.parse(req.getEntryDate())
                : LocalDate.now();

        List<StockLog> saved = req.getEntries().stream().map(row -> {
            StockItem item = stockItemRepository.findById(row.getStockItemId())
                    .orElseThrow(() -> new IllegalArgumentException("Item not found: " + row.getStockItemId()));

            // Upsert: reuse existing log for same item+date if already submitted
            StockLog logEntry = stockLogRepository
                    .findByStockItemIdAndEntryDate(item.getId(), date)
                    .orElse(new StockLog());

            logEntry.setStockItem(item);
            logEntry.setEntryDate(date);
            logEntry.setQuantity(row.getQuantity());
            logEntry.setQuantityBought(row.getQuantityBought());
            logEntry.setSubmittedBy(req.getSubmittedBy());
            logEntry.setNote(row.getNote());
            return stockLogRepository.save(logEntry);
        }).collect(Collectors.toList());

        log.info("[Stock] Entry submitted by {} for {} — {} items", req.getSubmittedBy(), date, saved.size());
        return saved.stream().map(StockLogResponse::from).collect(Collectors.toList());
    }

    // ── Log queries ──────────────────────────────────────────────────────────

    public List<StockLogResponse> getLogsForDate(LocalDate date) {
        return stockLogRepository.findByEntryDateOrderByStockItemNameAsc(date)
                .stream().map(StockLogResponse::from).collect(Collectors.toList());
    }

    public List<StockLogResponse> getLatestPerItem() {
        return stockLogRepository.findLatestPerItem()
                .stream().map(StockLogResponse::from).collect(Collectors.toList());
    }

    public List<String> getAvailableDates() {
        return stockLogRepository.findDistinctEntryDates()
                .stream().map(LocalDate::toString).collect(Collectors.toList());
    }

    // ── Daily sales ──────────────────────────────────────────────────────────

    @Transactional
    public SalesResponse upsertSales(SalesRequest req) {
        LocalDate date = req.getEntryDate() != null
                ? LocalDate.parse(req.getEntryDate())
                : LocalDate.now();
        // Always inserts a new entry — a day can have multiple manual sales
        // entries (Zomato, Swiggy, local cash, etc.), same as /audit/sales.
        DailySales sales = new DailySales();
        sales.setEntryDate(date);
        sales.setRevenue(req.getRevenue());
        sales.setNote(req.getNote());
        sales.setSubmittedBy(req.getSubmittedBy());
        return SalesResponse.from(dailySalesRepository.save(sales));
    }

    public List<SalesResponse> getSalesForMonth(int year, int month) {
        return dailySalesRepository.findByMonth(year, month)
                .stream().map(SalesResponse::from).collect(Collectors.toList());
    }

    // ── Monthly report ───────────────────────────────────────────────────────

    public List<DailyReportRow> getMonthlyReport(int year, int month) {
        List<StockLog> logs = stockLogRepository.findByMonth(year, month);
        // A day can have multiple manual sales entries — sum them for the report.
        Map<LocalDate, Double> salesMap = dailySalesRepository.findByMonth(year, month)
                .stream().collect(Collectors.groupingBy(DailySales::getEntryDate,
                        Collectors.summingDouble(DailySales::getRevenue)));

        // Group logs by date
        Map<LocalDate, List<StockLog>> byDate = new LinkedHashMap<>();
        for (StockLog log : logs) {
            byDate.computeIfAbsent(log.getEntryDate(), k -> new ArrayList<>()).add(log);
        }

        // Also include dates that have sales but no stock logs
        for (LocalDate date : salesMap.keySet()) {
            byDate.putIfAbsent(date, new ArrayList<>());
        }

        List<DailyReportRow> rows = new ArrayList<>();
        for (Map.Entry<LocalDate, List<StockLog>> entry : byDate.entrySet()) {
            LocalDate date = entry.getKey();
            List<StockLog> dayLogs = entry.getValue();

            List<DailyReportRow.PurchaseItem> purchases = dayLogs.stream()
                    .filter(l -> l.getQuantityBought() != null && l.getQuantityBought() > 0)
                    .map(l -> {
                        DailyReportRow.PurchaseItem p = new DailyReportRow.PurchaseItem();
                        p.setItemName(l.getStockItem().getName());
                        p.setUnit(l.getStockItem().getUnit());
                        p.setQuantityBought(l.getQuantityBought());
                        p.setUnitPrice(l.getStockItem().getUnitPrice());
                        p.setCost(l.getStockItem().getUnitPrice() != null
                                ? l.getQuantityBought() * l.getStockItem().getUnitPrice()
                                : null);
                        return p;
                    }).collect(Collectors.toList());

            double totalPurchaseCost = purchases.stream()
                    .mapToDouble(p -> p.getCost() != null ? p.getCost() : 0.0)
                    .sum();

            Double revenue = salesMap.get(date);
            Double profitLoss = (revenue != null) ? revenue - totalPurchaseCost : null;

            DailyReportRow row = new DailyReportRow();
            row.setDate(date.toString());
            row.setTotalPurchaseCost(totalPurchaseCost);
            row.setRevenue(revenue);
            row.setProfitLoss(profitLoss);
            row.setPurchases(purchases);
            rows.add(row);
        }

        rows.sort((a, b) -> b.getDate().compareTo(a.getDate())); // newest first
        return rows;
    }

    // ── Morning alert ────────────────────────────────────────────────────────

    /**
     * Called by the scheduler at 7 AM.
     * Reads yesterday's entries, finds items below threshold, sends one SMS.
     */
    public void runMorningAlert() {
        LocalDate yesterday = LocalDate.now().minusDays(1);
        List<StockLog> belowThreshold = stockLogRepository.findBelowThresholdForDate(yesterday);

        if (belowThreshold.isEmpty()) {
            log.info("[Scheduler] All items above threshold for {} — no SMS needed.", yesterday);
            return;
        }

        log.info("[Scheduler] {} item(s) below threshold for {} — sending SMS", belowThreshold.size(), yesterday);
        smsService.sendThresholdAlerts(belowThreshold);
    }
}
