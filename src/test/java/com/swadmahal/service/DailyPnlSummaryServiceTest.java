package com.swadmahal.service;

import com.swadmahal.model.*;
import com.swadmahal.repository.AuditPurchaseRepository;
import com.swadmahal.repository.DailySalesRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.StaffLedgerEntryRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DailyPnlSummaryServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 22);

    private final AuditPurchaseRepository purchases = mock(AuditPurchaseRepository.class);
    private final DailySalesRepository sales = mock(DailySalesRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final StaffLedgerEntryRepository ledger = mock(StaffLedgerEntryRepository.class);
    private final DailyPnlSummaryService service =
            new DailyPnlSummaryService(purchases, sales, orders, ledger, mock(FcmService.class));

    private static AuditPurchase purchase(LocalDate d, double amt) {
        AuditPurchase p = new AuditPurchase(); p.setEntryDate(d); p.setAmount(amt); return p;
    }

    private static Order order(LocalDate d, double amt, OrderStatus st) {
        Order o = new Order(); o.setOrderDate(d.atTime(13, 0)); o.setOrderAmount(amt); o.setOrderStatus(st); return o;
    }

    private static StaffLedgerEntry salary(double amt, StaffLedgerEntryType type, boolean active) {
        StaffMember m = new StaffMember(); m.setActive(active);
        StaffLedgerEntry e = new StaffLedgerEntry(); e.setStaff(m); e.setEntryType(type); e.setAmount(amt); return e;
    }

    @Test
    void yesterdayAndMonthMatchProfitLossTab() {
        DailySales zomato = new DailySales(); zomato.setEntryDate(DAY); zomato.setRevenue(1000.0);
        when(purchases.findByMonth(2026, 11)).thenReturn(List.of(purchase(DAY, 800), purchase(DAY.minusDays(1), 500)));
        when(sales.findByEntryDateBetween(any(), any())).thenReturn(List.of(zomato));
        when(orders.findByDateRange(any(), any())).thenReturn(List.of(
                order(DAY, 1200, OrderStatus.SERVED),
                order(DAY, 999, OrderStatus.CANCELLED),
                order(DAY.minusDays(2), 3000, OrderStatus.DELIVERED)));
        when(ledger.findByMonth(2026, 11)).thenReturn(List.of(
                salary(4000, StaffLedgerEntryType.TAKEN, true),
                salary(700, StaffLedgerEntryType.DUE, true),
                salary(900, StaffLedgerEntryType.TAKEN, false)));

        DailyPnlSummaryService.Summary s = service.summarize(DAY);

        assertEquals(2200, s.daySales());        // 1200 order + 1000 Zomato, cancelled excluded
        assertEquals(800, s.dayExpenses());
        assertEquals(1400, s.dayProfit());
        assertEquals(5200, s.monthSales());
        assertEquals(1300, s.monthExpenses());
        assertEquals(4000, s.monthSalary());     // TAKEN by active staff only, like the app
        assertEquals(-100, s.monthProfit());
        assertEquals("Yesterday (22 Nov): Profit ₹1,400", s.title());
        assertEquals("Sales ₹2,200 · Expenses ₹800\nNovember so far: Loss ₹100 (Sales ₹5,200, Spent ₹5,300 incl. salary ₹4,000)",
                s.body());
    }

    @Test
    void indianDigitGrouping() {
        assertEquals("₹1,23,456", DailyPnlSummaryService.rupees(123456));
        assertEquals("₹12,34,567", DailyPnlSummaryService.rupees(1234567));
        assertEquals("₹1,000", DailyPnlSummaryService.rupees(1000));
        assertEquals("₹999", DailyPnlSummaryService.rupees(999));
        assertEquals("₹0", DailyPnlSummaryService.rupees(0));
    }
}
