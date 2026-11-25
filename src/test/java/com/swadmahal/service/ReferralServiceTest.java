package com.swadmahal.service;

import com.swadmahal.model.Customer;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.model.PointsEntry;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PointsEntryRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReferralServiceTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 1, 12, 0);

    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final PointsEntryRepository points = mock(PointsEntryRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final ReferralService service = new ReferralService(customers, points, orders);

    private static PointsEntry e(int pts, LocalDateTime at, LocalDateTime expires) {
        PointsEntry e = new PointsEntry();
        e.setPoints(pts);
        e.setCreatedAt(at);
        e.setExpiresAt(expires);
        e.setType(pts > 0 ? PointsEntry.Type.EARN : PointsEntry.Type.REDEEM);
        return e;
    }

    private static Order order(OrderStatus status) {
        Order o = new Order();
        o.setOrderId("ORD-1");
        o.setOrderType(OrderType.ONLINE);
        o.setOrderStatus(status);
        return o;
    }

    private static Customer customer(String phone, String referredBy) {
        Customer c = new Customer();
        c.setPhone(phone);
        c.setReferredBy(referredBy);
        return c;
    }

    @Test
    void balanceSpendsOldestFirstAndDropsExpired() {
        List<PointsEntry> ledger = List.of(
                e(10, T0, T0.plusDays(90)),                       // lot A
                e(10, T0.plusDays(30), T0.plusDays(120)),         // lot B
                e(-15, T0.plusDays(40), null));                   // uses all of A, 5 of B
        assertEquals(5, ReferralService.balance(ledger, T0.plusDays(41)).available());
        // A would have expired by day 100 anyway; B's remaining 5 still count
        assertEquals(5, ReferralService.balance(ledger, T0.plusDays(100)).available());
        assertEquals(0, ReferralService.balance(ledger, T0.plusDays(121)).available());
        assertEquals(5, ReferralService.balance(ledger, T0.plusDays(115)).expiringSoon());
    }

    @Test
    void expiredPointsCanNotBeSpent() {
        List<PointsEntry> ledger = new ArrayList<>(List.of(
                e(10, T0, T0.plusDays(90)),
                e(10, T0.plusDays(80), T0.plusDays(170)),
                e(-10, T0.plusDays(95), null)));                  // A had lapsed → comes from B
        assertEquals(0, ReferralService.balance(ledger, T0.plusDays(96)).available());
    }

    @Test
    void redeemIsCappedByBalanceLimitAndBill() {
        when(points.findByPhoneOrderByCreatedAtAscIdAsc("p")).thenReturn(List.of(
                e(80, LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(89))));
        assertEquals(50, service.redeem("p", "ORD-A", 80, 500));      // per-order cap
        assertEquals(30, service.redeem("p", "ORD-B", 80, 30.6));     // what's left to pay
        assertEquals(20, service.redeem("p", "ORD-C", 20, 500));      // asked for less
        ArgumentCaptor<PointsEntry> saved = ArgumentCaptor.forClass(PointsEntry.class);
        verify(points, times(3)).save(saved.capture());
        assertEquals(-50, saved.getAllValues().get(0).getPoints());
        assertEquals("REDEEM:ORD-A", saved.getAllValues().get(0).getDedupeKey());
    }

    @Test
    void friendDiscountOnlyForReferredCustomerBeforeFirstRealOrder() {
        when(customers.findByPhone("new")).thenReturn(Optional.of(customer("new", "friend")));
        when(orders.findByMobileNumberOrderByOrderDateDesc("new")).thenReturn(List.of(order(OrderStatus.CANCELLED)));
        assertEquals(20, service.firstOrderDiscount("new"));

        when(orders.findByMobileNumberOrderByOrderDateDesc("new")).thenReturn(List.of(order(OrderStatus.DELIVERED)));
        assertEquals(0, service.firstOrderDiscount("new"));

        when(customers.findByPhone("plain")).thenReturn(Optional.of(customer("plain", null)));
        assertEquals(0, service.firstOrderDiscount("plain"));
    }

    @Test
    void referrerEarnsOnceWhenFriendsFirstOrderIsDelivered() {
        when(customers.findByReferredByIsNotNull()).thenReturn(List.of(customer("friend", "me")));
        when(orders.findByMobileNumberOrderByOrderDateDesc("friend")).thenReturn(List.of(order(OrderStatus.PICKED_UP)));
        service.awardDeliveredReferrals();
        verify(points, never()).save(any());

        when(orders.findByMobileNumberOrderByOrderDateDesc("friend")).thenReturn(List.of(order(OrderStatus.DELIVERED)));
        service.awardDeliveredReferrals();
        ArgumentCaptor<PointsEntry> saved = ArgumentCaptor.forClass(PointsEntry.class);
        verify(points).save(saved.capture());
        assertEquals("me", saved.getValue().getPhone());
        assertEquals(10, saved.getValue().getPoints());
        assertEquals("EARN:friend", saved.getValue().getDedupeKey());

        when(points.existsByDedupeKey("EARN:friend")).thenReturn(true);
        service.awardDeliveredReferrals();
        verify(points, times(1)).save(any());
    }

    @Test
    void cannotUseOwnCodeOrAfterOrdering() {
        Customer me = customer("me", null);
        me.setReferralCode("SANTUX2");
        when(customers.findByPhone("me")).thenReturn(Optional.of(me));
        when(customers.findByReferralCodeIgnoreCase("SANTUX2")).thenReturn(Optional.of(me));
        when(orders.findByMobileNumberOrderByOrderDateDesc("me")).thenReturn(List.of());
        assertThrows(IllegalArgumentException.class, () -> service.applyCode("me", "santux2", "dev1"));

        Customer old = customer("old", null);
        when(customers.findByPhone("old")).thenReturn(Optional.of(old));
        when(orders.findByMobileNumberOrderByOrderDateDesc("old")).thenReturn(List.of(order(OrderStatus.DELIVERED)));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.applyCode("old", "SANTUX2", "dev2"));
        assertTrue(ex.getMessage().contains("new customers"));
    }
}
