package com.swadmahal.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CampaignServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FcmService fcm = mock(FcmService.class);
    private final SmsService sms = mock(SmsService.class);
    private final GuestPushService guests = mock(GuestPushService.class);
    private final NotificationTrackingService tracking = mock(NotificationTrackingService.class);
    private final CampaignService service = new CampaignService(jdbc, fcm, sms, guests, tracking);

    @Test
    void personalisesWithFirstNameAndTidiesWhenMissing() {
        assertEquals("Hi Rajat, flat 20% off today!", CampaignService.personalise("Hi {name}, flat 20% off today!", "Rajat das"));
        assertEquals("Hi, flat 20% off today!", CampaignService.personalise("Hi {name}, flat 20% off today!", null));
        assertEquals("Hi, flat 20% off today!", CampaignService.personalise("Hi {name}, flat 20% off today!", "9932568722"));
    }

    @Test
    void detectsLinks() {
        assertTrue(CampaignService.hasLink("get it at https://x.y/app"));
        assertTrue(CampaignService.hasLink("visit sastabazaarcafe.in today"));
        assertFalse(CampaignService.hasLink("Flat 20% off today. Call 9749083818."));
    }

    @Test
    void pushForAppUsersSmsForOthers() {
        when(jdbc.queryForList(contains("customer_fcm_tokens"), eq(String.class))).thenReturn(List.of("9000000001"));
        doNothing().when(jdbc).query(anyString(), any(RowCallbackHandler.class));
        when(fcm.pushToCustomer(eq("9000000001"), any(), any(), any())).thenReturn(true);
        when(sms.sendSms(eq("9000000002"), any())).thenReturn(true);

        CampaignService.Result r = service.send(List.of("9000000001", "9000000002", "12345"), "Offer", "Hi {name}", false);
        assertEquals(1, r.push());
        assertEquals(1, r.sms());
        assertEquals(1, r.skipped());
        assertEquals(7.0, r.smsCostInr());
    }

    @Test
    void linkMessagesNeverGoBySms() {
        when(jdbc.queryForList(contains("customer_fcm_tokens"), eq(String.class))).thenReturn(Collections.emptyList());
        CampaignService.Result r = service.send(List.of("9000000002"), "x", "see sastabazaarcafe.in", false);
        assertEquals(0, r.sms());
        assertEquals(1, r.skipped());
        verify(sms, never()).sendSms(any(), any());
    }

    @Test
    void dryRunSendsNothingAndCapIsEnforced() {
        when(jdbc.queryForList(contains("customer_fcm_tokens"), eq(String.class))).thenReturn(List.of("9000000001"));
        CampaignService.Result r = service.send(List.of("9000000001", "9000000002"), "x", "Hello", true);
        assertEquals(1, r.push());
        assertEquals(1, r.sms());
        verifyNoInteractions(fcm, sms);
        List<String> many = Collections.nCopies(301, "9000000001");
        assertThrows(IllegalArgumentException.class, () -> service.send(many, "x", "y", true));
    }

    @Test
    void includeGuestsCountsGuestDevicesOnDryRunAndSendsOtherwise() {
        when(guests.guestTokens()).thenReturn(List.of("t1", "t2", "t3"));
        CampaignService.Result dry = service.send(List.of(), "x", "Hi {name}, offer", true, true);
        assertEquals(3, dry.guests());
        verify(guests, never()).send(anyString(), anyString());

        when(guests.guestTokensByVisitor()).thenReturn(java.util.Map.of("v1", "t1", "v2", "t2", "v3", "t3"));
        when(tracking.newSend(any(), any(), any(), any())).thenReturn(7L);
        when(guests.sendToTokens(anyList(), eq("x"), eq("Hi, offer"), eq(java.util.Map.of("nid", "7"))))
                .thenReturn(new int[]{2, 1});
        CampaignService.Result real = service.send(List.of(), "x", "Hi {name}, offer", false, true);
        assertEquals(2, real.guests());
        assertEquals(1, real.pushFailed());
        verify(tracking).addRecipients(eq(7L), argThat(r -> r.size() == 3));
    }
}
