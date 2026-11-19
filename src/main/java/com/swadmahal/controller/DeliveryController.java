package com.swadmahal.controller;

import com.swadmahal.service.DeliveryChargeService;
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

    @GetMapping("/quote")
    public ResponseEntity<DeliveryChargeService.Quote> quote(@RequestParam double lat, @RequestParam double lng) {
        return ResponseEntity.ok(deliveryChargeService.quote(lat, lng));
    }
}
