package com.swadmahal.controller;

import com.swadmahal.model.AuditPurchase;
import com.swadmahal.model.DailySales;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderItem;
import com.swadmahal.repository.AuditPurchaseRepository;
import com.swadmahal.repository.DailySalesRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/audit")
@RequiredArgsConstructor
@Slf4j
public class AuditController {

    private final AuditPurchaseRepository purchaseRepo;
    private final DailySalesRepository salesRepo;
    private final OrderRepository orderRepo;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * POST /v1/audit/purchase
     * Body: { "itemName": "Oil", "amount": 250.0, "note": "optional", "date": "2026-07-07" }
     */
    @PostMapping("/purchase")
    public ResponseEntity<AuditPurchase> addPurchase(@RequestBody Map<String, Object> body) {
        AuditPurchase p = new AuditPurchase();
        p.setItemName(body.get("itemName").toString());
        p.setAmount(Double.parseDouble(body.get("amount").toString()));
        p.setNote(body.containsKey("note") ? body.get("note").toString() : null);
        String date = body.containsKey("date") ? body.get("date").toString() : LocalDate.now().toString();
        p.setEntryDate(LocalDate.parse(date));
        AuditPurchase saved = purchaseRepo.save(p);
        log.info("[Audit] Purchase added: {} ₹{} on {}", saved.getItemName(), saved.getAmount(), saved.getEntryDate());
        return ResponseEntity.ok(saved);
    }

    /**
     * POST /v1/audit/sales
     * Body: { "date": "2026-07-07", "revenue": 5000.0, "note": "optional" }
     */
    @PostMapping("/sales")
    public ResponseEntity<Map<String, Object>> upsertSales(@RequestBody Map<String, Object> body) {
        String date = body.containsKey("date") ? body.get("date").toString() : LocalDate.now().toString();
        double revenue = Double.parseDouble(body.get("revenue").toString());
        String note = body.containsKey("note") ? body.get("note").toString() : null;

        LocalDate entryDate = LocalDate.parse(date);
        Optional<DailySales> existing = salesRepo.findByEntryDate(entryDate);
        DailySales sales = existing.orElse(new DailySales());
        sales.setEntryDate(entryDate);
        sales.setRevenue(revenue);
        sales.setNote(note);
        sales.setSubmittedBy("staff");
        salesRepo.save(sales);

        log.info("[Audit] Sales upserted: ₹{} on {}", revenue, entryDate);
        return ResponseEntity.ok(Map.of("status", "ok", "date", date, "revenue", revenue));
    }

    /**
     * GET /v1/audit/report?month=2026-07
     * Returns daily breakdown: purchases + sales + P&L
     */
    @GetMapping("/report")
    public ResponseEntity<List<Map<String, Object>>> getReport(
            @RequestParam(defaultValue = "") String month) {

        YearMonth ym = month.isBlank() ? YearMonth.now() : YearMonth.parse(month);
        int year = ym.getYear();
        int mon = ym.getMonthValue();

        List<AuditPurchase> purchases = purchaseRepo.findByMonth(year, mon);
        List<DailySales> sales = salesRepo.findByEntryDateBetween(
                LocalDate.of(year, mon, 1),
                LocalDate.of(year, mon, ym.lengthOfMonth()));

        // Group purchases by date
        Map<LocalDate, List<AuditPurchase>> purchasesByDate = purchases.stream()
                .collect(Collectors.groupingBy(AuditPurchase::getEntryDate));

        // Group sales by date
        Map<LocalDate, DailySales> salesByDate = sales.stream()
                .collect(Collectors.toMap(DailySales::getEntryDate, s -> s));

        // Union of all dates
        Set<LocalDate> allDates = new TreeSet<>(Comparator.reverseOrder());
        allDates.addAll(purchasesByDate.keySet());
        allDates.addAll(salesByDate.keySet());

        // Load all orders for the month up front (one query)
        List<Order> allOrders = orderRepo.findByDateRange(
                LocalDate.of(year, mon, 1).atStartOfDay(),
                LocalDate.of(year, mon, ym.lengthOfMonth()).atTime(23, 59, 59));
        Map<LocalDate, List<Order>> ordersByDate = allOrders.stream()
                .collect(Collectors.groupingBy(o -> o.getOrderDate().toLocalDate()));

        // Union of all dates (including days with only orders)
        allDates.addAll(ordersByDate.keySet());

        List<Map<String, Object>> result = new ArrayList<>();
        for (LocalDate date : allDates) {
            List<AuditPurchase> dayPurchases = purchasesByDate.getOrDefault(date, List.of());
            DailySales daySales = salesByDate.get(date);
            List<Order> dayOrders = ordersByDate.getOrDefault(date, List.of());

            double totalSpend = dayPurchases.stream().mapToDouble(AuditPurchase::getAmount).sum();
            double orderRevenue = dayOrders.stream()
                    .filter(o -> !o.getOrderStatus().name().equals("CANCELLED"))
                    .mapToDouble(Order::getOrderAmount).sum();
            Double manualRevenue = daySales != null ? daySales.getRevenue() : null;
            // Use manual revenue if entered, otherwise use order total
            Double revenue = manualRevenue != null ? manualRevenue : (orderRevenue > 0 ? orderRevenue : null);
            Double pl = revenue != null ? revenue - totalSpend : null;

            List<Map<String, Object>> purchaseList = dayPurchases.stream().map(p -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", p.getId());
                m.put("itemName", p.getItemName());
                m.put("amount", p.getAmount());
                m.put("note", p.getNote());
                return m;
            }).collect(Collectors.toList());

            List<Map<String, Object>> orderList = dayOrders.stream()
                    .sorted(Comparator.comparing(Order::getOrderDate).reversed())
                    .map(o -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("orderId", o.getOrderId());
                m.put("orderType", o.getOrderType() != null ? o.getOrderType().name() : null);
                m.put("tableNumber", o.getTableNumber());
                m.put("customerName", o.getCustomerName());
                m.put("orderAmount", o.getOrderAmount());
                m.put("orderStatus", o.getOrderStatus().name());
                m.put("time", o.getOrderDate() != null ? o.getOrderDate().format(DT_FMT) : null);
                m.put("paymentMethod", o.getPaymentMethod());
                List<Map<String, Object>> items = o.getItems().stream().map(i -> {
                    Map<String, Object> im = new LinkedHashMap<>();
                    im.put("productName", i.getProductName());
                    im.put("quantity", i.getQuantity());
                    im.put("totalPrice", i.getTotalPrice());
                    return im;
                }).collect(Collectors.toList());
                m.put("items", items);
                return m;
            }).collect(Collectors.toList());

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", date.toString());
            row.put("totalSpend", totalSpend);
            row.put("revenue", revenue);
            row.put("manualRevenue", manualRevenue);
            row.put("orderRevenue", orderRevenue > 0 ? orderRevenue : null);
            row.put("profitLoss", pl);
            row.put("purchases", purchaseList);
            row.put("orders", orderList);
            result.add(row);
        }

        return ResponseEntity.ok(result);
    }

    /**
     * DELETE /v1/audit/purchase/{id}
     */
    @DeleteMapping("/purchase/{id}")
    public ResponseEntity<Map<String, String>> deletePurchase(@PathVariable Long id) {
        purchaseRepo.deleteById(id);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }
}
