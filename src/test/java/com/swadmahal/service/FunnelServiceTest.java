package com.swadmahal.service;

import com.swadmahal.model.FunnelEvent;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.repository.FunnelEventRepository;
import com.swadmahal.repository.OrderRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FunnelServiceTest {

    private static Order order(OrderType type, OrderStatus status) {
        Order o = new Order();
        o.setOrderType(type);
        o.setOrderStatus(status);
        return o;
    }

    @Test
    void stepsInOrderWithLastWeekAndOnlineOrdersOnly() {
        FunnelEventRepository funnelRepo = mock(FunnelEventRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        LocalDate day = LocalDate.of(2026, 11, 24);
        when(funnelRepo.countByStage(day)).thenReturn(List.of(
                new Object[]{FunnelEvent.Stage.APP_OPEN, 40L},
                new Object[]{FunnelEvent.Stage.ADD_TO_CART, 9L}));
        when(funnelRepo.countByStage(day.minusDays(7))).thenReturn(List.<Object[]>of(
                new Object[]{FunnelEvent.Stage.APP_OPEN, 30L}));
        // 24 Nov IST = 23 Nov 18:30 → 24 Nov 18:30 UTC
        when(orderRepo.findByDateRange(eq(LocalDateTime.of(2026, 11, 23, 18, 30)), any())).thenReturn(List.of(
                order(OrderType.ONLINE, OrderStatus.DELIVERED),
                order(OrderType.ONLINE, OrderStatus.PENDING),
                order(OrderType.DINE_IN, OrderStatus.SERVED)));
        when(orderRepo.findByDateRange(eq(LocalDateTime.of(2026, 11, 16, 18, 30)), any())).thenReturn(List.of());

        FunnelService.Funnel f = new FunnelService(funnelRepo, orderRepo, mock(org.springframework.jdbc.core.JdbcTemplate.class)).funnel(day);

        assertEquals(LocalDate.of(2026, 11, 17), f.comparedWith());
        assertEquals(List.of("APP_OPEN", "MENU_BROWSE", "ADD_TO_CART", "CHECKOUT", "ORDER_PLACED", "DELIVERED"),
                f.steps().stream().map(FunnelService.Step::key).toList());
        assertEquals(new FunnelService.Step("APP_OPEN", "App opens", 40, 30), f.steps().get(0));
        assertEquals(0, f.steps().get(1).count());
        assertEquals(2, f.steps().get(4).count());
        assertEquals(1, f.steps().get(5).count());
    }

    private static FunnelEvent ev(String visitor, FunnelEvent.Stage stage, String phone) {
        FunnelEvent e = new FunnelEvent();
        e.setVisitorId(visitor);
        e.setStage(stage);
        e.setPhone(phone);
        return e;
    }

    @Test
    void dropOffsListLoggedInNonBuyersByFurthestStep() {
        FunnelEventRepository funnelRepo = mock(FunnelEventRepository.class);
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        LocalDate day = LocalDate.of(2026, 11, 28);
        when(funnelRepo.findByDay(day)).thenReturn(List.of(
                ev("v1", FunnelEvent.Stage.APP_OPEN, "9000000001"),
                ev("v1", FunnelEvent.Stage.ADD_TO_CART, "9000000001"),   // furthest for v1
                ev("v2", FunnelEvent.Stage.CHECKOUT, "9000000002"),      // ordered → left out
                ev("v3", FunnelEvent.Stage.MENU_BROWSE, null),           // not logged in → counted only
                ev("v4", FunnelEvent.Stage.APP_OPEN, "9000000004")));
        when(jdbc.queryForList(contains("order_type = 'ONLINE'"), eq(String.class), eq(day)))
                .thenReturn(List.of("9000000002"));

        FunnelService.DropOffs d = new FunnelService(funnelRepo, mock(OrderRepository.class), jdbc).dropOffs(day);

        assertEquals(1, d.anonymous());
        assertEquals(List.of("9000000001", "9000000004"), d.people().stream().map(FunnelService.DropOff::phone).toList());
        assertEquals("ADD_TO_CART", d.people().get(0).furthest());
    }
}
