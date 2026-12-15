package com.swadmahal.controller;

import com.swadmahal.model.AuditPurchase;
import com.swadmahal.model.Customer;
import com.swadmahal.model.DailySales;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderItem;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.model.StaffAttendance;
import com.swadmahal.model.StaffAttendanceStatus;
import com.swadmahal.model.StaffLedgerEntry;
import com.swadmahal.model.StaffLedgerEntryType;
import com.swadmahal.model.StaffMember;
import com.swadmahal.repository.AuditPurchaseRepository;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.repository.DailySalesRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.StaffAttendanceRepository;
import com.swadmahal.repository.StaffLedgerEntryRepository;
import com.swadmahal.repository.StaffMemberRepository;
import com.swadmahal.service.DailyPnlSummaryService;
import com.swadmahal.service.FcmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import com.swadmahal.service.OutletService;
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
    private final DailyPnlSummaryService dailyPnlSummaryService;
    private final DailySalesRepository salesRepo;
    private final OrderRepository orderRepo;
    private final CustomerRepository customerRepo;
    private final FcmService fcmService;
    private final StaffMemberRepository staffRepo;
    private final StaffLedgerEntryRepository staffLedgerRepo;
    private final StaffAttendanceRepository staffAttendanceRepo;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int PAID_LEAVE_DAYS_PER_MONTH = 4;

    /**
     * POST /v1/audit/purchase
     * Body: { "itemName": "Oil", "amount": 250.0, "note": "optional", "date": "2026-07-07", "paid": true }
     * "paid" is optional (default true); false records the purchase as due.
     */
    @PostMapping("/purchase")
    public ResponseEntity<AuditPurchase> addPurchase(@RequestBody Map<String, Object> body) {
        AuditPurchase p = new AuditPurchase();
        p.setItemName(body.get("itemName").toString());
        p.setAmount(Double.parseDouble(body.get("amount").toString()));
        p.setNote(body.containsKey("note") ? body.get("note").toString() : null);
        String date = body.containsKey("date") ? body.get("date").toString() : LocalDate.now().toString();
        p.setEntryDate(LocalDate.parse(date));
        boolean paid = body.get("paid") == null || Boolean.parseBoolean(body.get("paid").toString());
        p.setPaid(paid);
        if (paid) p.setPaidOn(p.getEntryDate());
        AuditPurchase saved = purchaseRepo.save(p);
        log.info("[Audit] Purchase added: {} ₹{} on {} ({})", saved.getItemName(), saved.getAmount(),
                saved.getEntryDate(), paid ? "paid" : "due");
        return ResponseEntity.ok(saved);
    }

    /**
     * POST /v1/audit/sales
     * Adds a new manual sales entry for a day — does NOT overwrite existing
     * entries for that date, since a day can have several (Zomato, Swiggy,
     * local cash, a second Zomato account, etc.).
     * Body: { "date": "2026-07-07", "revenue": 5000.0, "source": "Zomato #1", "note": "optional" }
     */
    @PostMapping("/sales")
    public ResponseEntity<DailySales> addSales(@RequestBody Map<String, Object> body) {
        String date = body.containsKey("date") ? body.get("date").toString() : LocalDate.now().toString();
        double revenue = Double.parseDouble(body.get("revenue").toString());
        String source = body.containsKey("source") ? body.get("source").toString() : null;
        String note = body.containsKey("note") ? body.get("note").toString() : null;

        DailySales sales = new DailySales();
        sales.setEntryDate(LocalDate.parse(date));
        sales.setRevenue(revenue);
        sales.setSource(source);
        sales.setNote(note);
        sales.setSubmittedBy("staff");
        DailySales saved = salesRepo.save(sales);

        log.info("[Audit] Sales added: {} ₹{} on {}", source, revenue, date);
        return ResponseEntity.ok(saved);
    }

    /**
     * DELETE /v1/audit/sales/{id}
     */
    @DeleteMapping("/sales/{id}")
    public ResponseEntity<Map<String, String>> deleteSales(@PathVariable Long id) {
        salesRepo.deleteById(id);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    /**
     * GET /v1/audit/report?month=2026-07
     * Returns daily breakdown: purchases + sales + P&L
     */
    /**
     * GET /v1/audit/daily-summary?date=2026-11-22 — preview of the 11 AM push
     * (defaults to yesterday, IST). Read-only; sends nothing.
     */
    @GetMapping("/daily-summary")
    public ResponseEntity<DailyPnlSummaryService.Summary> dailySummary(
            @RequestParam(required = false) String date) {
        LocalDate day = date == null || date.isBlank()
                ? LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusDays(1)
                : LocalDate.parse(date);
        return ResponseEntity.ok(dailyPnlSummaryService.summarize(day));
    }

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

        // Group sales by date — a day can have multiple manual sales entries
        Map<LocalDate, List<DailySales>> salesByDate = sales.stream()
                .collect(Collectors.groupingBy(DailySales::getEntryDate));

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
            List<DailySales> daySales = salesByDate.getOrDefault(date, List.of());
            List<Order> dayOrders = ordersByDate.getOrDefault(date, List.of());

            double totalSpend = dayPurchases.stream().mapToDouble(AuditPurchase::getAmount).sum();
            double orderRevenue = dayOrders.stream()
                    .filter(o -> !o.getOrderStatus().name().equals("CANCELLED"))
                    .mapToDouble(Order::getOrderAmount).sum();

            // Item-level profit (sell − cost), from costs snapshotted on each
            // OrderItem at order-creation time — null per item until its menu
            // item has a cost price set, so a null total means nothing in that
            // day's orders has a cost price configured yet.
            List<OrderItem> dayOrderItems = dayOrders.stream()
                    .filter(o -> !o.getOrderStatus().name().equals("CANCELLED"))
                    .flatMap(o -> o.getItems().stream())
                    .collect(Collectors.toList());
            boolean anyCostSet = dayOrderItems.stream().anyMatch(i -> i.getTotalCost() != null);
            Double itemProfitTotal = anyCostSet
                    ? dayOrderItems.stream()
                        .filter(i -> i.getTotalCost() != null)
                        .mapToDouble(i -> i.getTotalPrice() - i.getTotalCost())
                        .sum()
                    : null;
            double manualRevenueSum = daySales.stream().mapToDouble(DailySales::getRevenue).sum();
            Double manualRevenue = daySales.isEmpty() ? null : manualRevenueSum;
            // Total revenue = orders placed through the app + all manual sales entries
            // (Zomato, Swiggy, local cash, etc.) for the day.
            double revenueTotal = orderRevenue + manualRevenueSum;
            Double revenue = revenueTotal > 0 ? revenueTotal : null;
            Double pl = revenue != null ? revenue - totalSpend : (totalSpend > 0 ? -totalSpend : null);

            List<Map<String, Object>> purchaseList = dayPurchases.stream()
                    .map(this::purchaseMap).collect(Collectors.toList());

            List<Map<String, Object>> manualSalesList = daySales.stream().map(s -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.getId());
                m.put("source", s.getSource());
                m.put("revenue", s.getRevenue());
                m.put("note", s.getNote());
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
                    im.put("totalCost", i.getTotalCost());
                    im.put("itemProfit", i.getTotalCost() != null ? i.getTotalPrice() - i.getTotalCost() : null);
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
            row.put("itemProfitTotal", itemProfitTotal);
            row.put("purchases", purchaseList);
            row.put("orders", orderList);
            row.put("manualSales", manualSalesList);
            result.add(row);
        }

        return ResponseEntity.ok(result);
    }

    /**
     * PATCH /v1/audit/purchase/{id}/paid
     * Body: { "paid": true, "paidOn": "2026-12-15" (optional, default today) }
     * Marks a due purchase as paid, or flips it back to due.
     */
    @PatchMapping("/purchase/{id}/paid")
    public ResponseEntity<?> setPurchasePaid(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Optional<AuditPurchase> found = purchaseRepo.findById(id);
        if (found.isEmpty()) return ResponseEntity.notFound().build();
        AuditPurchase p = found.get();
        boolean paid = body.get("paid") == null || Boolean.parseBoolean(body.get("paid").toString());
        p.setPaid(paid);
        if (paid) {
            Object on = body.get("paidOn");
            p.setPaidOn(on != null && !on.toString().isBlank() ? LocalDate.parse(on.toString()) : LocalDate.now(OutletService.IST));
        } else {
            p.setPaidOn(null);
        }
        AuditPurchase saved = purchaseRepo.save(p);
        log.info("[Audit] Purchase {} marked {}", id, paid ? "paid" : "due");
        return ResponseEntity.ok(purchaseMap(saved));
    }

    /**
     * GET /v1/audit/purchases/due
     * Everything still owed, across all months: { totalDue, count, items: [...] }
     */
    @GetMapping("/purchases/due")
    public ResponseEntity<Map<String, Object>> duePurchases() {
        List<AuditPurchase> due = purchaseRepo.findDue();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("totalDue", due.stream().mapToDouble(AuditPurchase::getAmount).sum());
        res.put("count", due.size());
        res.put("items", due.stream().map(this::purchaseMap).collect(Collectors.toList()));
        return ResponseEntity.ok(res);
    }

    private Map<String, Object> purchaseMap(AuditPurchase p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("date", p.getEntryDate() != null ? p.getEntryDate().toString() : null);
        m.put("itemName", p.getItemName());
        m.put("amount", p.getAmount());
        m.put("note", p.getNote());
        m.put("paid", p.isPaidOrLegacy());
        m.put("paidOn", p.getPaidOn() != null ? p.getPaidOn().toString() : null);
        return m;
    }

    /**
     * DELETE /v1/audit/purchase/{id}
     */
    @DeleteMapping("/purchase/{id}")
    public ResponseEntity<Map<String, String>> deletePurchase(@PathVariable Long id) {
        purchaseRepo.deleteById(id);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    /**
     * GET /v1/audit/product-stats?month=2026-10
     * Top 10 best-selling items for the month, by total quantity across all
     * non-cancelled orders (dine-in + online), aggregated from daily order data.
     */
    @GetMapping("/product-stats")
    public ResponseEntity<List<Map<String, Object>>> getProductStats(
            @RequestParam(defaultValue = "") String month) {

        YearMonth ym = month.isBlank() ? YearMonth.now() : YearMonth.parse(month);
        int year = ym.getYear();
        int mon = ym.getMonthValue();

        List<Order> allOrders = orderRepo.findByDateRange(
                LocalDate.of(year, mon, 1).atStartOfDay(),
                LocalDate.of(year, mon, ym.lengthOfMonth()).atTime(23, 59, 59));

        Map<String, Integer> qtyByProduct = new HashMap<>();
        Map<String, Double> revenueByProduct = new HashMap<>();
        Map<String, Double> costByProduct = new HashMap<>();
        Set<String> productsWithCost = new HashSet<>();
        for (Order o : allOrders) {
            if (o.getOrderStatus().name().equals("CANCELLED")) continue;
            for (OrderItem item : o.getItems()) {
                qtyByProduct.merge(item.getProductName(), item.getQuantity(), Integer::sum);
                revenueByProduct.merge(item.getProductName(), item.getTotalPrice(), Double::sum);
                if (item.getTotalCost() != null) {
                    costByProduct.merge(item.getProductName(), item.getTotalCost(), Double::sum);
                    productsWithCost.add(item.getProductName());
                }
            }
        }

        List<Map<String, Object>> result = qtyByProduct.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(10)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("productName", e.getKey());
                    m.put("quantitySold", e.getValue());
                    double revenue = revenueByProduct.get(e.getKey());
                    m.put("revenue", revenue);
                    boolean hasCost = productsWithCost.contains(e.getKey());
                    m.put("cost", hasCost ? costByProduct.get(e.getKey()) : null);
                    m.put("profit", hasCost ? revenue - costByProduct.get(e.getKey()) : null);
                    return m;
                })
                .collect(Collectors.toList());

        return ResponseEntity.ok(result);
    }

    /**
     * GET /v1/audit/app-stats
     * Headline numbers for the Settings tab: real app installs (Customer rows
     * — only counted once per person, on their first OTP login; a raw APK
     * download count was misleading since it counted every reinstall/retry
     * as a new install), distinct customers who've ordered, and fulfilled-
     * order counts (served vs delivered kept separate since dine-in and
     * delivery are different flows).
     */
    @GetMapping("/app-stats")
    public ResponseEntity<Map<String, Object>> getAppStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("installs", customerRepo.count());
        stats.put("distinctCustomers", orderRepo.countDistinctOnlineCustomers());
        stats.put("delivered", orderRepo.countByOrderStatus(OrderStatus.DELIVERED));
        stats.put("served", orderRepo.countByOrderStatus(OrderStatus.SERVED));
        return ResponseEntity.ok(stats);
    }

    /**
     * GET /v1/audit/app-stats/daily?month=2026-10
     * Day-by-day breakdown for the month: real installs that day (first OTP
     * login — see getAppStats), first-time ONLINE customers that day (not
     * repeat orders — grouped by each customer's earliest ONLINE order),
     * delivered/served completions that day.
     */
    @GetMapping("/app-stats/daily")
    public ResponseEntity<List<Map<String, Object>>> getDailyAppStats(
            @RequestParam(defaultValue = "") String month) {

        YearMonth ym = month.isBlank() ? YearMonth.now() : YearMonth.parse(month);
        int year = ym.getYear();
        int mon = ym.getMonthValue();
        LocalDate monthStart = LocalDate.of(year, mon, 1);
        LocalDate monthEnd = LocalDate.of(year, mon, ym.lengthOfMonth());

        List<Customer> newInstalls = customerRepo.findByDateRange(
                monthStart.atStartOfDay(), monthEnd.atTime(23, 59, 59));
        Map<LocalDate, Long> installsByDate = newInstalls.stream()
                .collect(Collectors.groupingBy(c -> c.getCreatedAt().toLocalDate(), Collectors.counting()));

        // First-ever ONLINE order date per mobile number, across ALL history (not
        // just this month) — so a customer who first ordered in September but
        // ordered again in October doesn't get miscounted as "new" in October.
        List<Order> allOnlineOrders = orderRepo.findAll().stream()
                .filter(o -> o.getOrderType() == OrderType.ONLINE)
                .collect(Collectors.toList());
        Map<String, LocalDate> firstOnlineOrderDate = new HashMap<>();
        for (Order o : allOnlineOrders) {
            LocalDate d = o.getOrderDate().toLocalDate();
            firstOnlineOrderDate.merge(o.getMobileNumber(), d, (a, b) -> a.isBefore(b) ? a : b);
        }
        Map<LocalDate, Long> newCustomersByDate = firstOnlineOrderDate.values().stream()
                .filter(d -> !d.isBefore(monthStart) && !d.isAfter(monthEnd))
                .collect(Collectors.groupingBy(d -> d, Collectors.counting()));

        List<Order> monthOrders = orderRepo.findByDateRange(monthStart.atStartOfDay(), monthEnd.atTime(23, 59, 59));
        Map<LocalDate, Long> deliveredByDate = monthOrders.stream()
                .filter(o -> o.getOrderStatus() == OrderStatus.DELIVERED)
                .collect(Collectors.groupingBy(o -> o.getOrderDate().toLocalDate(), Collectors.counting()));
        Map<LocalDate, Long> servedByDate = monthOrders.stream()
                .filter(o -> o.getOrderStatus() == OrderStatus.SERVED)
                .collect(Collectors.groupingBy(o -> o.getOrderDate().toLocalDate(), Collectors.counting()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (LocalDate d = monthStart; !d.isAfter(monthEnd); d = d.plusDays(1)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", d.toString());
            row.put("installs", installsByDate.getOrDefault(d, 0L));
            row.put("newCustomers", newCustomersByDate.getOrDefault(d, 0L));
            row.put("delivered", deliveredByDate.getOrDefault(d, 0L));
            row.put("served", servedByDate.getOrDefault(d, 0L));
            result.add(row);
        }
        return ResponseEntity.ok(result);
    }

    /**
     * POST /v1/audit/broadcast
     * Sends a promo/announcement to customers, auto-picking the channel per
     * recipient: push notification if they have the app (a registered FCM
     * token), SMS fallback if not (requires Twilio to be enabled).
     * Body: {
     *   "title": "50% off today!", "body": "Order now and save.",
     *   "scope": "APP_ONLY" | "ALL"   // default ALL
     * }
     * scope=APP_ONLY targets only customers with a registered FCM token.
     * "testMobile": "98..." sends a push to that one customer only (no SMS).
     * scope=ALL additionally includes every distinct mobile number from order
     * history (ONLINE + DINE_IN) that has no FCM token — those get SMS instead.
     */
    @PostMapping("/broadcast")
    public ResponseEntity<Map<String, Object>> broadcast(@RequestBody Map<String, String> body) {
        String title = body.get("title");
        String message = body.get("body");
        String scope = body.getOrDefault("scope", "ALL");
        if (title == null || title.isBlank() || message == null || message.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        String testMobile = body.get("testMobile");
        if (testMobile != null && !testMobile.isBlank()) {
            return ResponseEntity.ok(fcmService.testPush(testMobile.trim(), title, message));
        }
        Map<String, Object> result = fcmService.broadcast(title, message, "ALL".equalsIgnoreCase(scope));
        log.info("[Audit] Broadcast sent: \"{}\" scope={} result={}", title, scope, result);
        return ResponseEntity.ok(result);
    }

    // ── Staff salary tracking ──────────────────────────────────────────────

    /**
     * GET /v1/audit/staff
     * Lists all active staff members.
     */
    @GetMapping("/staff")
    public ResponseEntity<List<StaffMember>> listStaff() {
        return ResponseEntity.ok(staffRepo.findByActiveTrueOrderByNameAsc());
    }

    /**
     * POST /v1/audit/staff
     * Body: { "name": "Ramesh", "monthlySalary": 12000.0 }
     */
    @PostMapping("/staff")
    public ResponseEntity<StaffMember> addStaff(@RequestBody Map<String, Object> body) {
        StaffMember s = new StaffMember();
        s.setName(body.get("name").toString());
        s.setMonthlySalary(Double.parseDouble(body.get("monthlySalary").toString()));
        s.setActive(true);
        StaffMember saved = staffRepo.save(s);
        log.info("[Audit] Staff added: {} salary ₹{}", saved.getName(), saved.getMonthlySalary());
        return ResponseEntity.ok(saved);
    }

    /**
     * PATCH /v1/audit/staff/{id}
     * Body: { "name": "Ramesh", "monthlySalary": 13000.0, "active": true }
     */
    @PatchMapping("/staff/{id}")
    public ResponseEntity<StaffMember> updateStaff(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        StaffMember s = staffRepo.findById(id).orElseThrow();
        if (body.containsKey("name")) s.setName(body.get("name").toString());
        if (body.containsKey("monthlySalary")) s.setMonthlySalary(Double.parseDouble(body.get("monthlySalary").toString()));
        if (body.containsKey("active")) s.setActive((Boolean) body.get("active"));
        StaffMember saved = staffRepo.save(s);
        return ResponseEntity.ok(saved);
    }

    /**
     * POST /v1/audit/staff/{id}/entry
     * Records a dated TAKEN (advance paid) or DUE (extra owed) entry.
     * Body: { "entryType": "TAKEN", "amount": 2000.0, "date": "2026-10-15", "note": "optional" }
     */
    @PostMapping("/staff/{id}/entry")
    public ResponseEntity<StaffLedgerEntry> addStaffEntry(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        StaffMember s = staffRepo.findById(id).orElseThrow();
        StaffLedgerEntry e = new StaffLedgerEntry();
        e.setStaff(s);
        e.setEntryType(StaffLedgerEntryType.valueOf(body.get("entryType").toString().toUpperCase()));
        e.setAmount(Double.parseDouble(body.get("amount").toString()));
        String date = body.containsKey("date") ? body.get("date").toString() : LocalDate.now().toString();
        e.setEntryDate(LocalDate.parse(date));
        e.setNote(body.containsKey("note") ? body.get("note").toString() : null);
        StaffLedgerEntry saved = staffLedgerRepo.save(e);
        log.info("[Audit] Staff entry: {} {} ₹{} on {}", s.getName(), saved.getEntryType(), saved.getAmount(), saved.getEntryDate());
        return ResponseEntity.ok(saved);
    }

    /**
     * DELETE /v1/audit/staff/entry/{entryId}
     */
    @DeleteMapping("/staff/entry/{entryId}")
    public ResponseEntity<Map<String, String>> deleteStaffEntry(@PathVariable Long entryId) {
        staffLedgerRepo.deleteById(entryId);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    /**
     * GET /v1/audit/staff/report?month=2026-10
     * Per staff member for the month: base salary, taken, due, an
     * attendance-based deduction, remaining (= monthlySalary - taken + due
     * - attendanceDeduction), the dated ledger entries, and an attendance
     * summary + daily log.
     *
     * Attendance policy: a day with no recorded entry defaults to counted
     * as present (never deducted) — ABSENT/HALF_DAY must be marked
     * explicitly. Each staff member gets 4 paid absence days per month
     * (HALF_DAY counts as 0.5 toward this allowance); each day beyond the
     * 4 deducts monthlySalary/30 (half that for a half-day).
     */
    @GetMapping("/staff/report")
    public ResponseEntity<List<Map<String, Object>>> getStaffReport(
            @RequestParam(defaultValue = "") String month) {

        YearMonth ym = month.isBlank() ? YearMonth.now() : YearMonth.parse(month);
        List<StaffMember> staff = staffRepo.findByActiveTrueOrderByNameAsc();
        List<StaffLedgerEntry> entries = staffLedgerRepo.findByMonth(ym.getYear(), ym.getMonthValue());
        Map<Long, List<StaffLedgerEntry>> entriesByStaff = entries.stream()
                .collect(Collectors.groupingBy(e -> e.getStaff().getId()));
        List<StaffAttendance> attendance = staffAttendanceRepo.findByMonth(ym.getYear(), ym.getMonthValue());
        Map<Long, List<StaffAttendance>> attendanceByStaff = attendance.stream()
                .collect(Collectors.groupingBy(a -> a.getStaff().getId()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (StaffMember s : staff) {
            List<StaffLedgerEntry> staffEntries = entriesByStaff.getOrDefault(s.getId(), List.of());
            double taken = staffEntries.stream()
                    .filter(e -> e.getEntryType() == StaffLedgerEntryType.TAKEN)
                    .mapToDouble(StaffLedgerEntry::getAmount).sum();
            double due = staffEntries.stream()
                    .filter(e -> e.getEntryType() == StaffLedgerEntryType.DUE)
                    .mapToDouble(StaffLedgerEntry::getAmount).sum();

            List<Map<String, Object>> entryList = staffEntries.stream().map(e -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", e.getId());
                m.put("entryType", e.getEntryType().name());
                m.put("amount", e.getAmount());
                m.put("date", e.getEntryDate().toString());
                m.put("note", e.getNote());
                return m;
            }).collect(Collectors.toList());

            List<StaffAttendance> staffAttendance = attendanceByStaff.getOrDefault(s.getId(), List.of());
            long presentCount = staffAttendance.stream().filter(a -> a.getStatus() == StaffAttendanceStatus.PRESENT).count();
            long absentCount = staffAttendance.stream().filter(a -> a.getStatus() == StaffAttendanceStatus.ABSENT).count();
            long halfDayCount = staffAttendance.stream().filter(a -> a.getStatus() == StaffAttendanceStatus.HALF_DAY).count();

            double absentDaysEquivalent = absentCount + 0.5 * halfDayCount;
            double excessAbsentDays = Math.max(0, absentDaysEquivalent - PAID_LEAVE_DAYS_PER_MONTH);
            double dailyRate = s.getMonthlySalary() / 30.0;
            double attendanceDeduction = excessAbsentDays * dailyRate;
            double remaining = s.getMonthlySalary() - taken + due - attendanceDeduction;

            List<Map<String, Object>> attendanceList = staffAttendance.stream()
                    .sorted(Comparator.comparing(StaffAttendance::getEntryDate))
                    .map(a -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("date", a.getEntryDate().toString());
                m.put("status", a.getStatus().name());
                return m;
            }).collect(Collectors.toList());

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("staffId", s.getId());
            row.put("name", s.getName());
            row.put("monthlySalary", s.getMonthlySalary());
            row.put("taken", taken);
            row.put("due", due);
            row.put("attendanceDeduction", attendanceDeduction);
            row.put("remaining", remaining);
            row.put("entries", entryList);
            row.put("presentCount", presentCount);
            row.put("absentCount", absentCount);
            row.put("halfDayCount", halfDayCount);
            row.put("attendance", attendanceList);
            result.add(row);
        }

        return ResponseEntity.ok(result);
    }

    /**
     * POST /v1/audit/staff/{id}/attendance
     * Marks (or overwrites) a staff member's attendance status for a date.
     * Body: { "date": "2026-10-15", "status": "PRESENT" | "ABSENT" | "HALF_DAY" }
     */
    @PostMapping("/staff/{id}/attendance")
    public ResponseEntity<StaffAttendance> markAttendance(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        StaffMember s = staffRepo.findById(id).orElseThrow();
        LocalDate date = LocalDate.parse(body.get("date").toString());
        StaffAttendanceStatus status = StaffAttendanceStatus.valueOf(body.get("status").toString().toUpperCase());

        StaffAttendance a = staffAttendanceRepo.findByStaffIdAndEntryDate(id, date).orElseGet(StaffAttendance::new);
        a.setStaff(s);
        a.setEntryDate(date);
        a.setStatus(status);
        StaffAttendance saved = staffAttendanceRepo.save(a);
        log.info("[Audit] Attendance marked: {} {} on {}", s.getName(), saved.getStatus(), saved.getEntryDate());
        return ResponseEntity.ok(saved);
    }

    /**
     * DELETE /v1/audit/staff/attendance/{attendanceId}
     */
    @DeleteMapping("/staff/attendance/{attendanceId}")
    public ResponseEntity<Map<String, String>> deleteAttendance(@PathVariable Long attendanceId) {
        staffAttendanceRepo.deleteById(attendanceId);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }
}
