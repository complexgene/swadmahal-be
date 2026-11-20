package com.swadmahal.controller;

import com.swadmahal.service.CustomerJwtService;
import com.swadmahal.service.DeliveryChargeService;
import com.swadmahal.service.RiderOtpService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * GET /v1/delivery/quote?lat=..&lng=.. — distance from the outlet and the
 * delivery charge for that address, shown in the customer's cart. The same
 * calculation is re-run server-side when the order is placed.
 */
@RestController
@RequestMapping("/delivery")
@RequiredArgsConstructor
public class DeliveryController {

    private final DeliveryChargeService deliveryChargeService;
    private final CustomerJwtService customerJwtService;

    @GetMapping("/quote")
    public ResponseEntity<DeliveryChargeService.Quote> quote(
            @RequestParam double lat, @RequestParam double lng,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String phone = authorization != null && authorization.startsWith("Bearer ")
                ? customerJwtService.validateAndGetPhone(authorization.substring(7)) : null;
        return ResponseEntity.ok(deliveryChargeService.quote(lat, lng, RiderOtpService.REVIEWER_PHONE.equals(phone)));
    }
}
