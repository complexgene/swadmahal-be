package com.swadmahal.controller;

import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Razorpay order creation — kept separate from the real food order. The
 * customer app creates a Razorpay order here, pays via the SDK, then calls
 * POST /orders/create with the returned payment IDs (verified server-side
 * in OrderService before the food order is persisted). A failed/abandoned
 * payment this way never leaves a half-finished order visible to the kitchen.
 */
@RestController
@RequestMapping("/payments/razorpay")
@RequiredArgsConstructor
@Slf4j
public class PaymentController {

    @Value("${razorpay.key-id}")
    private String keyId;

    @Value("${razorpay.key-secret}")
    private String keySecret;

    /**
     * POST /v1/payments/razorpay/order
     * Body: { "amount": 349.0 }  (rupees; converted to paise for Razorpay)
     * Response: { "razorpayOrderId": "order_...", "amount": 34900, "keyId": "rzp_..." }
     */
    @PostMapping("/order")
    public ResponseEntity<?> createOrder(@RequestBody Map<String, Object> body) {
        try {
            double amountRupees = ((Number) body.get("amount")).doubleValue();
            int amountPaise = (int) Math.round(amountRupees * 100);

            RazorpayClient client = new RazorpayClient(keyId, keySecret);
            com.razorpay.Order order = client.orders.create(new org.json.JSONObject()
                    .put("amount", amountPaise)
                    .put("currency", "INR")
                    .put("receipt", "rcpt-" + UUID.randomUUID().toString().substring(0, 8)));

            return ResponseEntity.ok(Map.of(
                    "razorpayOrderId", order.get("id").toString(),
                    "amount", amountPaise,
                    "keyId", keyId
            ));
        } catch (RazorpayException e) {
            log.error("[Razorpay] order creation failed", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Could not create payment order"));
        }
    }
}
