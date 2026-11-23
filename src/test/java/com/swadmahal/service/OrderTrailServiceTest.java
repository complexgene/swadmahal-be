package com.swadmahal.service;

import com.swadmahal.model.*;
import com.swadmahal.repository.FeedbackRepository;
import com.swadmahal.repository.OrderEventRepository;
import com.swadmahal.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OrderTrailServiceTest {

    private final OrderRepository orders = mock(OrderRepository.class);
    private final OrderEventRepository events = mock(OrderEventRepository.class);
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OrderTrailService service = new OrderTrailService(orders, events, feedback, jdbc);

    private Order order() {
        Order o = new Order();
        o.setOrderId("ORD-1");
        o.setOrderType(OrderType.ONLINE);
        o.setOrderStatus(OrderStatus.DELIVERED);
        o.setOrderAmount(68.0);
        o.setPaymentMethod("Razorpay");
        o.setPromoCode("FREEDEL");
        o.setDeliveryCharge(0.0);
        o.setOrderDate(LocalDateTime.of(2026, 11, 23, 14, 30, 54));   // UTC → 20:00:54 IST
        o.setPreparingAt(LocalDateTime.of(2026, 11, 23, 14, 31, 10));
        o.setItems(List.of());
        when(orders.findByOrderId("ORD-1")).thenReturn(Optional.of(o));
        when(feedback.findByOrderId("ORD-1")).thenReturn(Optional.empty());
        return o;
    }

    private static OrderEvent stored(OrderEvent.Type type, OrderEvent.Actor actor, String to, LocalDateTime at) {
        OrderEvent e = new OrderEvent();
        e.setOrderId("ORD-1"); e.setType(type); e.setActor(actor); e.setToStatus(to); e.setAt(at);
        return e;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> eventsOf(Map<String, Object> trail) {
        return (List<Map<String, Object>>) trail.get("events");
    }

    @Test
    void olderOrderFallsBackToItsOwnTimestampsInIst() {
        order();
        when(events.findByOrderIdOrderByAtAscIdAsc("ORD-1")).thenReturn(List.of());
        when(jdbc.queryForList(startsWith("SELECT ro.id"), eq("ORD-1"))).thenReturn(List.of());

        Map<String, Object> trail = service.trail("ORD-1");
        List<Map<String, Object>> ev = eventsOf(trail);

        assertEquals(true, trail.get("partialHistory"));
        assertEquals("Order placed", ev.get(0).get("title"));
        assertEquals("2026-11-23 20:00:54", ev.get(0).get("time"));
        assertEquals("₹68 · Razorpay · promo FREEDEL · delivery ₹0", ev.get(0).get("detail"));
        assertEquals(false, ev.get(0).get("recorded"));
        assertEquals("Accepted — preparing", ev.get(1).get("title"));
    }

    @Test
    void riderLogReplacesMirroredStatusAndShowsPayout() {
        order();
        when(events.findByOrderIdOrderByAtAscIdAsc("ORD-1")).thenReturn(List.of(
                stored(OrderEvent.Type.PLACED, OrderEvent.Actor.CUSTOMER, "PENDING", LocalDateTime.of(2026, 11, 23, 14, 30, 54)),
                stored(OrderEvent.Type.STATUS, OrderEvent.Actor.PARTNER, "PREPARING", LocalDateTime.of(2026, 11, 23, 14, 31, 10)),
                stored(OrderEvent.Type.STATUS, OrderEvent.Actor.RIDER, "DELIVERED", LocalDateTime.of(2026, 11, 23, 15, 36, 14))));
        Map<String, Object> ro = new HashMap<>();
        ro.put("id", 38L); ro.put("status", "DELIVERED"); ro.put("rider_name", "Pritam");
        when(jdbc.queryForList(startsWith("SELECT ro.id"), eq("ORD-1"))).thenReturn(List.of(ro));
        Map<String, Object> delivered = new HashMap<>();
        delivered.put("event_type", "DELIVERED"); delivered.put("detail", "₹80.00");
        delivered.put("rider_name", "Pritam"); delivered.put("t", "2026-11-23 15:36:14");
        when(jdbc.queryForList(startsWith("SELECT a.event_type"), eq(38L))).thenReturn(List.of(delivered));
        Map<String, Object> earn = new HashMap<>();
        earn.put("amount", 80); earn.put("payout_id", 5L); earn.put("method", "UPI");
        earn.put("payout_amount", 80); earn.put("deliveries", 1); earn.put("paid_at", "2026-11-24 06:00:00");
        when(jdbc.queryForList(startsWith("SELECT e.amount"), eq(38L))).thenReturn(List.of(earn));

        Map<String, Object> trail = service.trail("ORD-1");
        List<String> titles = eventsOf(trail).stream().map(e -> (String) e.get("title")).toList();

        assertEquals(List.of("Order placed", "Accepted — preparing", "Pritam delivered", "Rider paid by UPI"), titles);
        assertEquals("Earned ₹80.00", eventsOf(trail).get(2).get("detail"));
        assertEquals("2026-11-23 21:06:14", eventsOf(trail).get(2).get("time"));
        @SuppressWarnings("unchecked")
        Map<String, Object> rider = (Map<String, Object>) trail.get("rider");
        assertEquals(true, rider.get("paid"));
        assertEquals("2026-11-24 11:30:00", rider.get("paidAt"));
        assertFalse(rider.containsKey("_logged"));
    }
}
