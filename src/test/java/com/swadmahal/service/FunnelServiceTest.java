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

        FunnelService.Funnel f = new FunnelService(funnelRepo, orderRepo).funnel(day);

        assertEquals(LocalDate.of(2026, 11, 17), f.comparedWith());
        assertEquals(List.of("APP_OPEN", "MENU_BROWSE", "ADD_TO_CART", "CHECKOUT", "ORDER_PLACED", "DELIVERED"),
                f.steps().stream().map(FunnelService.Step::key).toList());
        assertEquals(new FunnelService.Step("APP_OPEN", "App opens", 40, 30), f.steps().get(0));
        assertEquals(0, f.steps().get(1).count());
        assertEquals(2, f.steps().get(4).count());
        assertEquals(1, f.steps().get(5).count());
    }
}
