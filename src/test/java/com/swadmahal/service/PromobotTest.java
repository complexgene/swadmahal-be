package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PromoCodeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PromobotTest {

    private static PromoCode code(String c, int pct, int cap, int min) {
        PromoCode p = new PromoCode();
        p.setCode(c);
        p.setDiscountPercent(pct);
        p.setCapRupees(cap);
        p.setMinOrderValue(min);
        p.setActive(true);
        p.setFirstOrderOnly(false);
        p.setFreeDelivery(false);
        return p;
    }

    private static PromoCode personal(String phone, LocalDateTime expires) {
        PromoCode p = code("PBABC234", 20, 60, 199);
        p.setPhone(phone);
        p.setMaxUses(1);
        p.setExpiresAt(expires);
        p.setSource("PROMOBOT");
        return p;
    }

    private static PromoEligibility eligibility(int uses, PromoCode... all) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(contains("promo_code = ?"), eq(Integer.class), anyString())).thenReturn(uses);
        PromoCodeRepository repo = mock(PromoCodeRepository.class);
        when(repo.findAllByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of(all));
        DineInFloor floor = mock(DineInFloor.class);
        when(floor.allowance(anyDouble(), any())).thenReturn(Double.POSITIVE_INFINITY);
        return new PromoEligibility(repo, mock(OrderRepository.class), jdbc, floor);
    }

    @Test
    void savingsCapAndFreeDelivery() {
        assertEquals(40, PromoEligibility.savings(code("A", 20, 60, 0), 200, 30));
        assertEquals(60, PromoEligibility.savings(code("A", 20, 60, 0), 900, 30));
        PromoCode fd = code("FREEDEL", 0, 0, 0);
        fd.setFreeDelivery(true);
        assertEquals(30, PromoEligibility.savings(fd, 500, 30));
    }

    @Test
    void personalCodeOnlyForOwnerUnusedAndUnexpired() {
        LocalDateTime later = LocalDateTime.now(FunnelService.IST).plusHours(2);
        PromoCode p = personal("9800000001", later);
        assertNull(eligibility(0, p).reject(p, "9800000001", 250));
        assertNotNull(eligibility(0, p).reject(p, "9800000002", 250));                  // someone else
        assertNotNull(eligibility(1, p).reject(p, "9800000001", 250));                  // used
        assertTrue(eligibility(0, p).reject(p, "9800000001", 150).startsWith("Add ₹49")); // below minimum
        PromoCode old = personal("9800000001", LocalDateTime.now(FunnelService.IST).minusMinutes(1));
        assertTrue(eligibility(0, old).reject(old, "9800000001", 250).contains("expired"));
    }

    @Test
    void bestPicksBiggestSavingAndHidesOthersPersonalCodes() {
        LocalDateTime later = LocalDateTime.now(FunnelService.IST).plusHours(2);
        PromoCode pub = code("SWDOFF30", 30, 400, 299);
        PromoCode mine = personal("9800000001", later);
        PromoCode theirs = personal("9800000002", later);
        theirs.setCode("PBZZZ999");
        PromoEligibility e = eligibility(0, pub, mine, theirs);
        assertEquals("PBABC234", e.best("9800000001", 250, 0).getCode()); // public needs ₹299
        assertEquals("SWDOFF30", e.best("9800000001", 400, 0).getCode()); // 30% of 400 beats ₹60
        assertNull(e.best("9800000003", 250, 0));
        assertEquals(List.of("SWDOFF30"), e.offersFor(null).stream().map(m -> m.get("code")).toList());
        assertEquals("PBABC234", e.offersFor("9800000001").get(0).get("code")); // personal first
    }

    @Test
    void messageFilling() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 23, 18, 0);
        assertEquals("9 PM", PromobotService.until(LocalDateTime.of(2026, 12, 23, 21, 0), now));
        assertEquals("tomorrow 6:30 PM", PromobotService.until(LocalDateTime.of(2026, 12, 24, 18, 30), now));
        PromoCode c = personal("9800000001", LocalDateTime.now(FunnelService.IST).plusHours(3));
        String body = PromobotService.fill("{name}, {offer} on it — code {code}", c, null);
        assertTrue(body.startsWith("20% off up to ₹60 on it"), body);
        assertTrue(body.endsWith("PBABC234"));
    }

    @Test
    void codeNameSaysTheDeal() {
        var r = new PromobotService.Rule("CART_LEFT", "", "", true, 20, 60, 199, 3, null, "", "");
        String c = PromobotService.codeName(r, new java.util.Random(1));
        org.junit.jupiter.api.Assertions.assertTrue(c.matches("PB20UPTO60-[A-Z2-9]{3}"), c);
        var noCap = new PromobotService.Rule("X", "", "", true, 15, 0, 199, 3, null, "", "");
        org.junit.jupiter.api.Assertions.assertTrue(PromobotService.codeName(noCap, new java.util.Random(1)).startsWith("PB15OFF-"));
    }
}
