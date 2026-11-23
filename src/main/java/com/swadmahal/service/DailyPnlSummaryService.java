package com.swadmahal.service;

import com.swadmahal.model.AuditPurchase;
import com.swadmahal.model.DailySales;
import com.swadmahal.model.Order;
import com.swadmahal.model.StaffLedgerEntry;
import com.swadmahal.model.StaffLedgerEntryType;
import com.swadmahal.repository.AuditPurchaseRepository;
import com.swadmahal.repository.DailySalesRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.StaffLedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Every morning at 11:00 IST, pushes yesterday's expenses, sales and
 * profit/loss plus the month-so-far totals to the partner app. Figures match
 * the Analytics → Profit/Loss tab: sales = app orders (not cancelled) + manual
 * sales entries; month spend = expenses + salary paid to active staff.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyPnlSummaryService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

    private final AuditPurchaseRepository purchaseRepo;
    private final DailySalesRepository salesRepo;
    private final OrderRepository orderRepo;
    private final StaffLedgerEntryRepository staffLedgerRepo;
    private final FcmService fcmService;

    public record Summary(LocalDate day, double daySales, double dayExpenses,
                          double monthSales, double monthExpenses, double monthSalary,
                          String title, String body) {
        public double dayProfit() { return daySales - dayExpenses; }
        public double monthSpent() { return monthExpenses + monthSalary; }
        public double monthProfit() { return monthSales - monthSpent(); }
    }

    @Scheduled(cron = "0 0 11 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "DailyPnlSummary_morningPush", lockAtLeastFor = "PT55S", lockAtMostFor = "PT2M")
    public void sendMorningSummary() {
        Summary s = summarize(LocalDate.now(IST).minusDays(1));
        log.info("[PnL] 11 AM summary: {} | {}", s.title(), s.body().replace('\n', ' '));
        fcmService.sendSummaryToPartner(s.title(), s.body());
    }

    @Transactional(readOnly = true)
    public Summary summarize(LocalDate day) {
        YearMonth ym = YearMonth.from(day);
        LocalDate first = ym.atDay(1), last = ym.atEndOfMonth();

        List<AuditPurchase> purchases = purchaseRepo.findByMonth(ym.getYear(), ym.getMonthValue());
        List<DailySales> manualSales = salesRepo.findByEntryDateBetween(first, last);
        List<Order> orders = orderRepo.findByDateRange(first.atStartOfDay(), last.atTime(23, 59, 59)).stream()
                .filter(o -> !o.getOrderStatus().name().equals("CANCELLED"))
                .toList();
        double monthSalary = staffLedgerRepo.findByMonth(ym.getYear(), ym.getMonthValue()).stream()
                .filter(e -> e.getEntryType() == StaffLedgerEntryType.TAKEN)
                .filter(e -> !Boolean.FALSE.equals(e.getStaff().getActive()))
                .mapToDouble(StaffLedgerEntry::getAmount).sum();

        double dayExpenses = purchases.stream().filter(p -> day.equals(p.getEntryDate()))
                .mapToDouble(AuditPurchase::getAmount).sum();
        double daySales = orders.stream().filter(o -> day.equals(o.getOrderDate().toLocalDate()))
                .mapToDouble(Order::getOrderAmount).sum()
                + manualSales.stream().filter(m -> day.equals(m.getEntryDate()))
                .mapToDouble(DailySales::getRevenue).sum();
        double monthExpenses = purchases.stream().mapToDouble(AuditPurchase::getAmount).sum();
        double monthSales = orders.stream().mapToDouble(Order::getOrderAmount).sum()
                + manualSales.stream().mapToDouble(DailySales::getRevenue).sum();

        double dayPl = daySales - dayExpenses;
        double monthSpent = monthExpenses + monthSalary;
        double monthPl = monthSales - monthSpent;
        String title = "Yesterday (" + day.format(DAY) + "): " + (dayPl >= 0 ? "Profit " : "Loss ") + rupees(Math.abs(dayPl));
        String body = "Sales " + rupees(daySales) + " · Expenses " + rupees(dayExpenses) + "\n"
                + day.format(MONTH) + " so far: " + (monthPl >= 0 ? "Profit " : "Loss ") + rupees(Math.abs(monthPl))
                + " (Sales " + rupees(monthSales) + ", Spent " + rupees(monthSpent)
                + (monthSalary > 0 ? " incl. salary " + rupees(monthSalary) : "") + ")";
        return new Summary(day, daySales, dayExpenses, monthSales, monthExpenses, monthSalary, title, body);
    }

    /** ₹ with Indian digit grouping (1,23,456) — Java's formatter only groups in threes. */
    static String rupees(double v) {
        String digits = Long.toString(Math.round(Math.abs(v)));
        StringBuilder out = new StringBuilder();
        int n = digits.length();
        for (int i = 0; i < n; i++) {
            int fromEnd = n - i;
            out.append(digits.charAt(i));
            if (fromEnd > 1 && (fromEnd == 4 || (fromEnd > 4 && fromEnd % 2 == 0))) out.append(',');
        }
        return (v < 0 ? "-₹" : "₹") + out;
    }
}
