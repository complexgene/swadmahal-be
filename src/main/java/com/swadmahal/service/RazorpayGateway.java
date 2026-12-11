package com.swadmahal.service;

import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Read-only view of Razorpay's own records, for the partner app's order audit:
 * the gateway order, every payment attempt made on it, and any refunds.
 * Amounts are in paise; times are UTC LocalDateTimes like the rest of this JVM.
 */
@Service
public class RazorpayGateway {

    public record GatewayOrder(String id, long amountPaise, String status, int attempts,
                               LocalDateTime createdAt, List<Payment> payments) {}

    public record Payment(String id, long amountPaise, String status, String method, String methodDetail,
                          boolean captured, LocalDateTime createdAt, Long feePaise, Long taxPaise,
                          String error, List<Refund> refunds) {}

    public record Refund(String id, long amountPaise, String status, LocalDateTime createdAt) {}

    @Value("${razorpay.key-id}")
    private String keyId;

    @Value("${razorpay.key-secret}")
    private String keySecret;

    /** The gateway order and its payment attempts, oldest first. */
    public GatewayOrder order(String razorpayOrderId) throws RazorpayException {
        RazorpayClient client = new RazorpayClient(keyId, keySecret);
        JSONObject o = client.orders.fetch(razorpayOrderId).toJson();

        List<Payment> payments = new ArrayList<>();
        for (com.razorpay.Payment p : client.orders.fetchPayments(razorpayOrderId)) {
            JSONObject j = p.toJson();
            List<Refund> refunds = new ArrayList<>();
            if (j.optLong("amount_refunded") > 0) {
                for (com.razorpay.Refund r : client.payments.fetchAllRefunds(j.getString("id"))) {
                    JSONObject rj = r.toJson();
                    refunds.add(new Refund(rj.getString("id"), rj.optLong("amount"), rj.optString("status"),
                            utc(rj.optLong("created_at"))));
                }
            }
            payments.add(new Payment(j.getString("id"), j.optLong("amount"), j.optString("status"),
                    j.optString("method", null), methodDetail(j), j.optBoolean("captured"),
                    utc(j.optLong("created_at")), optPaise(j, "fee"), optPaise(j, "tax"),
                    j.isNull("error_description") ? null : j.optString("error_description"), refunds));
        }
        payments.sort(Comparator.comparing(Payment::createdAt));

        return new GatewayOrder(o.getString("id"), o.optLong("amount"), o.optString("status"),
                o.optInt("attempts"), utc(o.optLong("created_at")), payments);
    }

    /** The bit of the payment method worth showing staff: UPI id, bank, wallet or card network. */
    private static String methodDetail(JSONObject j) {
        return switch (j.optString("method")) {
            case "upi" -> j.isNull("vpa") ? null : j.optString("vpa");
            case "netbanking" -> j.isNull("bank") ? null : j.optString("bank");
            case "wallet" -> j.isNull("wallet") ? null : j.optString("wallet");
            case "card" -> j.optJSONObject("card") != null ? j.getJSONObject("card").optString("network", null) : null;
            default -> null;
        };
    }

    private static Long optPaise(JSONObject j, String key) {
        return j.isNull(key) ? null : j.optLong(key);
    }

    private static LocalDateTime utc(long epochSeconds) {
        return epochSeconds > 0 ? LocalDateTime.ofEpochSecond(epochSeconds, 0, ZoneOffset.UTC) : null;
    }
}
