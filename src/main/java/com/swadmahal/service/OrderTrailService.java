package com.swadmahal.service;

import com.swadmahal.dto.OrderResponse;
import com.swadmahal.model.Feedback;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderEvent;
import com.swadmahal.model.OrderType;
import com.swadmahal.repository.FeedbackRepository;
import com.swadmahal.repository.OrderEventRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Builds the partner app's order audit view: one timeline per order made of
 *  - order_events (everything recorded since the audit log was added),
 *  - the order's own timestamps, for older orders that predate the log,
 *  - Razorpay's own record of an online payment (every attempt, refunds),
 *  - the rider backend's order_audit_log / earnings / payouts. Those tables
 *    live in the same database; they're read here with plain read-only SQL
 *    rather than through the rider API so the partner key stays app-side.
 *
 * Times: this JVM's LocalDateTimes are UTC, and the rider tables store UTC
 * wall-clock values (read as strings to avoid any driver conversion). Every
 * time in the response is converted to IST for display.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderTrailService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SQL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String SQL_TIME = "%Y-%m-%d %H:%i:%s";
    /** Statuses the rider backend owns — when its own log has them, the mirrored order status change is redundant. */
    private static final Set<String> RIDER_STATUSES = Set.of("ASSIGNED", "ACCEPTED", "PICKED_UP", "DELIVERED", "CANCELLED");

    private final OrderRepository orderRepository;
    private final OrderEventRepository eventRepository;
    private final FeedbackRepository feedbackRepository;
    private final JdbcTemplate jdbc;
    private final RazorpayGateway razorpay;

    /** Newest first. Blank query → that IST day's orders (today by default). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> search(String q, LocalDate day) {
        List<Order> orders;
        if (q == null || q.isBlank()) {
            LocalDate d = day != null ? day : LocalDate.now(IST);
            LocalDateTime from = d.atStartOfDay(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            orders = new ArrayList<>(orderRepository.findByDateRange(from, from.plusDays(1).minusNanos(1)));
            Collections.reverse(orders);
        } else {
            String term = q.trim().toUpperCase(Locale.ROOT).replace("#", "");
            orders = jdbc.queryForList(
                    "SELECT order_id FROM orders WHERE UPPER(order_id) LIKE ? OR mobile_number LIKE ? "
                            + "OR UPPER(customer_name) LIKE ? ORDER BY order_date DESC LIMIT 50",
                    String.class, "%" + term + "%", "%" + term + "%", "%" + term + "%")
                    .stream()
                    .map(orderRepository::findByOrderId)
                    .flatMap(Optional::stream)
                    .toList();
        }
        return orders.stream().map(this::summary).toList();
    }

    /**
     * Order history for Analytics → Orders: every order in [from, to] (IST days),
     * newest first, each with its items and the customer's feedback (if any).
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(LocalDate fromDay, LocalDate toDay) {
        LocalDateTime from = fromDay.atStartOfDay(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime to = toDay.plusDays(1).atStartOfDay(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().minusNanos(1);
        List<Order> orders = new ArrayList<>(orderRepository.findByDateRange(from, to));
        orders.sort(Comparator.comparing(Order::getOrderDate, Comparator.nullsLast(Comparator.naturalOrder())).reversed());

        Map<String, Feedback> fbByOrder = new HashMap<>();
        if (!orders.isEmpty()) {
            for (Feedback f : feedbackRepository.findByOrderIdIn(orders.stream().map(Order::getOrderId).toList())) {
                fbByOrder.putIfAbsent(f.getOrderId(), f);
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Order o : orders) {
            Map<String, Object> m = summary(o);
            m.put("paymentMethod", o.getPaymentMethod());
            m.put("cancelledBy", o.getCancelledBy());
            m.put("cancelReason", o.getCancelReason());
            m.put("instructions", o.getInstructions());
            List<Map<String, Object>> items = new ArrayList<>();
            if (o.getItems() != null) {
                o.getItems().forEach(i -> {
                    Map<String, Object> im = new LinkedHashMap<>();
                    im.put("name", i.getProductName());
                    im.put("quantity", i.getQuantity());
                    im.put("totalPrice", i.getTotalPrice());
                    items.add(im);
                });
            }
            m.put("items", items);
            Feedback fb = fbByOrder.get(o.getOrderId());
            if (fb != null) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("serviceRating", fb.getServiceRating());
                f.put("atmosphereRating", fb.getAtmosphereRating());
                f.put("itemRatings", fb.getItemRatings());
                f.put("comment", fb.getComment());
                f.put("time", ist(fb.getCreatedAt()));
                m.put("feedback", f);
            } else {
                m.put("feedback", null);
            }
            out.add(m);
        }
        return out;
    }

    private Map<String, Object> summary(Order o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", o.getOrderId());
        m.put("orderType", o.getOrderType() != null ? o.getOrderType().name() : "ONLINE");
        m.put("tableNumber", o.getTableNumber());
        m.put("customerName", o.getCustomerName());
        m.put("customerPhone", o.getMobileNumber());
        m.put("orderAmount", o.getOrderAmount());
        m.put("orderStatus", o.getOrderStatus().name());
        m.put("time", ist(o.getOrderDate()));
        m.put("itemCount", o.getItems() == null ? 0 : o.getItems().stream().mapToInt(i -> i.getQuantity()).sum());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> trail(String orderId) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));

        List<Map<String, Object>> events = new ArrayList<>();
        List<OrderEvent> stored = eventRepository.findByOrderIdOrderByAtAscIdAsc(orderId);
        Map<String, Object> rider = riderSide(orderId, events);
        @SuppressWarnings("unchecked")
        Set<String> riderLogged = rider != null ? (Set<String>) rider.remove("_logged") : Set.of();

        Set<OrderEvent.Type> storedTypes = EnumSet.noneOf(OrderEvent.Type.class);
        Set<String> storedStatuses = new HashSet<>();
        for (OrderEvent e : stored) {
            storedTypes.add(e.getType());
            if (e.getType() == OrderEvent.Type.STATUS) storedStatuses.add(e.getToStatus());
            if (e.getType() == OrderEvent.Type.STATUS && e.getActor() == OrderEvent.Actor.RIDER
                    && riderLogged.contains(e.getToStatus())) continue;
            events.add(event(e.getAt(), "ORDER", e.getActor().name(), title(e), e.getDetail(), true));
        }

        // Older orders have no stored events — fall back to the timestamps on the order itself.
        if (!storedTypes.contains(OrderEvent.Type.PLACED)) {
            events.add(event(order.getOrderDate(), "ORDER", null, "Order placed", placedSummary(order), false));
        }
        if (order.getPreparingAt() != null && !storedStatuses.contains("PREPARING")) {
            events.add(event(order.getPreparingAt(), "ORDER", null, "Accepted — preparing", null, false));
        }
        if (order.isRiderBroadcastSent() && order.getRiderBroadcastAt() != null
                && !storedTypes.contains(OrderEvent.Type.SENT_TO_RIDERS)) {
            events.add(event(order.getRiderBroadcastAt(), "ORDER", "SYSTEM", "Sent to riders", null, false));
        }
        if (rider == null) {
            if (order.getAssignedAt() != null && !storedStatuses.contains("ASSIGNED"))
                events.add(event(order.getAssignedAt(), "ORDER", null, "Rider assigned", order.getRiderName(), false));
            if (order.getPickedUpAt() != null && !storedStatuses.contains("PICKED_UP"))
                events.add(event(order.getPickedUpAt(), "ORDER", null, "Picked up", order.getRiderName(), false));
            if (order.getDeliveredAt() != null && !storedStatuses.contains("DELIVERED"))
                events.add(event(order.getDeliveredAt(), "ORDER", null, "Delivered", order.getRiderName(), false));
        }

        Map<String, Object> payment = paymentSide(order, events);

        Feedback fb = feedbackRepository.findByOrderId(orderId).orElse(null);
        Map<String, Object> feedback = null;
        if (fb != null) {
            feedback = new LinkedHashMap<>();
            feedback.put("serviceRating", fb.getServiceRating());
            feedback.put("atmosphereRating", fb.getAtmosphereRating());
            feedback.put("itemRatings", fb.getItemRatings());
            feedback.put("comment", fb.getComment());
            feedback.put("time", ist(fb.getCreatedAt()));
            events.add(event(fb.getCreatedAt(), "FEEDBACK", "CUSTOMER",
                    "Customer feedback" + (fb.getServiceRating() != null ? " — service " + fb.getServiceRating() + "★" : ""),
                    fb.getComment(), true));
        }

        events.sort(Comparator.comparing(e -> (String) e.get("time"), Comparator.nullsLast(Comparator.naturalOrder())));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", OrderResponse.from(order, 0));
        out.put("placedAt", ist(order.getOrderDate()));
        out.put("paymentMethod", order.getPaymentMethod());
        out.put("razorpayPaymentId", order.getRazorpayPaymentId());
        out.put("payment", payment);
        out.put("rider", rider);
        out.put("feedback", feedback);
        out.put("events", events);
        out.put("partialHistory", stored.isEmpty());
        return out;
    }

    /**
     * Razorpay's view of an online payment, adding each attempt and refund to [events];
     * null for orders not paid through Razorpay. If Razorpay can't be reached the
     * timeline says so instead of failing the whole audit.
     */
    private Map<String, Object> paymentSide(Order order, List<Map<String, Object>> events) {
        String gatewayOrderId = order.getRazorpayOrderId();
        if (gatewayOrderId == null) return null;

        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("razorpayOrderId", gatewayOrderId);
        payment.put("razorpayPaymentId", order.getRazorpayPaymentId());
        events.add(event(order.getOrderDate(), "PAYMENT", "SYSTEM", "Payment verified",
                "Razorpay signature checked by the server before the order was accepted · "
                        + order.getRazorpayPaymentId(), true));

        RazorpayGateway.GatewayOrder g;
        try {
            g = razorpay.order(gatewayOrderId);
        } catch (Exception e) {
            log.warn("[Razorpay] could not fetch {} for order {}", gatewayOrderId, order.getOrderId(), e);
            payment.put("error", "Razorpay details unavailable: " + e.getMessage());
            events.add(event(order.getOrderDate(), "PAYMENT", "SYSTEM", "Razorpay details unavailable",
                    e.getMessage(), false));
            return payment;
        }

        events.add(event(g.createdAt(), "PAYMENT", "CUSTOMER", "Payment started",
                "₹" + paise(g.amountPaise()) + " · Razorpay order " + g.id(), true));

        long refunded = 0;
        for (RazorpayGateway.Payment p : g.payments()) {
            String how = p.method() == null ? "" : " by " + methodLabel(p.method());
            String title = switch (p.status()) {
                case "captured", "refunded" -> "Paid ₹" + paise(p.amountPaise()) + how;
                case "authorized" -> "₹" + paise(p.amountPaise()) + " authorised" + how + " — not captured yet";
                case "failed" -> "Payment failed" + how;
                default -> "Payment attempt" + how + " (" + p.status() + ")";
            };
            List<String> detail = new ArrayList<>();
            if (p.methodDetail() != null) detail.add(p.methodDetail());
            detail.add(p.id());
            if (p.error() != null) detail.add(p.error());
            if (p.feePaise() != null) {
                detail.add("Razorpay fee ₹" + paise(p.feePaise())
                        + (p.taxPaise() != null && p.taxPaise() > 0 ? " incl. GST ₹" + paise(p.taxPaise()) : ""));
            }
            events.add(event(p.createdAt(), "PAYMENT", "CUSTOMER", title, String.join(" · ", detail), true));

            for (RazorpayGateway.Refund r : p.refunds()) {
                refunded += r.amountPaise();
                events.add(event(r.createdAt(), "PAYMENT", "PARTNER", "Refunded ₹" + paise(r.amountPaise()),
                        r.id() + " · " + r.status(), true));
            }

            if (p.id().equals(order.getRazorpayPaymentId())) {
                payment.put("status", p.status());
                payment.put("method", p.method() == null ? null : methodLabel(p.method()));
                payment.put("methodDetail", p.methodDetail());
                payment.put("amount", p.amountPaise() / 100.0);
                payment.put("fee", p.feePaise() == null ? null : p.feePaise() / 100.0);
                long orderPaise = Math.round((order.getOrderAmount() == null ? 0 : order.getOrderAmount()) * 100);
                if (p.amountPaise() != orderPaise) {
                    payment.put("mismatch", "Paid ₹" + paise(p.amountPaise()) + " but the order total is ₹"
                            + rupees(order.getOrderAmount()));
                }
            }
        }
        payment.put("attempts", g.payments().size());
        payment.put("refunded", refunded / 100.0);
        return payment;
    }

    private static String methodLabel(String method) {
        return switch (method) {
            case "upi" -> "UPI";
            case "card" -> "card";
            case "netbanking" -> "net banking";
            case "wallet" -> "wallet";
            case "emi" -> "EMI";
            default -> method;
        };
    }

    private static String paise(long paise) {
        return rupees(paise / 100.0);
    }

    /** Rider backend's view of the order, adding its log to [events]; null if it never reached the rider backend. */
    private Map<String, Object> riderSide(String orderId, List<Map<String, Object>> events) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT ro.id, ro.status, ro.delivery_fee, ro.customer_rating, ro.customer_rating_comment, "
                        + "r.name AS rider_name, r.phone AS rider_phone "
                        + "FROM rider_orders ro LEFT JOIN riders r ON r.id = ro.rider_id "
                        + "WHERE ro.swadmahal_order_id = ? ORDER BY ro.id DESC LIMIT 1", orderId);
        if (rows.isEmpty()) return null;
        Map<String, Object> ro = rows.get(0);
        long riderOrderId = ((Number) ro.get("id")).longValue();

        Set<String> logged = new HashSet<>();
        for (Map<String, Object> l : jdbc.queryForList(
                "SELECT a.event_type, a.detail, r.name AS rider_name, DATE_FORMAT(a.created_at, '" + SQL_TIME + "') AS t "
                        + "FROM order_audit_log a LEFT JOIN riders r ON r.id = a.rider_id "
                        + "WHERE a.order_id = ? ORDER BY a.created_at, a.id", riderOrderId)) {
            String type = (String) l.get("event_type");
            String name = l.get("rider_name") != null ? (String) l.get("rider_name") : "Rider";
            String detail = (String) l.get("detail");
            String title = switch (type) {
                case "CREATED" -> "Rider app: looking for a rider";
                case "ASSIGNED" -> "Offered to " + name;
                case "ACCEPTED" -> name + " accepted";
                case "REJECTED" -> name + " declined";
                case "ACCEPT_REJECTED" -> name + "'s accept was refused";
                case "PICKED_UP" -> name + " picked up the order";
                case "DELIVERED" -> name + " delivered";
                case "CANCELLED" -> "Rider app: order cancelled";
                default -> type;
            };
            if ("CREATED".equals(type)) detail = null; // just echoes the order id
            if ("DELIVERED".equals(type) && detail != null) detail = "Earned " + detail;
            logged.add(type);
            events.add(event(utc((String) l.get("t")), "RIDER", "RIDER", title, detail, true));
        }

        Map<String, Object> rider = new LinkedHashMap<>();
        rider.put("name", ro.get("rider_name"));
        rider.put("phone", ro.get("rider_phone"));
        rider.put("status", ro.get("status"));
        rider.put("deliveryFee", ro.get("delivery_fee"));
        rider.put("customerRating", ro.get("customer_rating"));
        rider.put("customerRatingComment", ro.get("customer_rating_comment"));

        List<Map<String, Object>> earn = jdbc.queryForList(
                "SELECT e.amount, p.id AS payout_id, p.method, p.amount AS payout_amount, p.deliveries, "
                        + "DATE_FORMAT(p.paid_at, '" + SQL_TIME + "') AS paid_at "
                        + "FROM earnings_records e LEFT JOIN rider_payouts p ON p.id = e.payout_id "
                        + "WHERE e.order_id = ? ORDER BY e.id DESC LIMIT 1", riderOrderId);
        if (!earn.isEmpty()) {
            Map<String, Object> e = earn.get(0);
            rider.put("earned", e.get("amount"));
            boolean paid = e.get("payout_id") != null;
            rider.put("paid", paid);
            if (paid) {
                LocalDateTime paidAt = utc((String) e.get("paid_at"));
                rider.put("paidAt", ist(paidAt));
                rider.put("paidMethod", e.get("method"));
                events.add(event(paidAt, "PAYOUT", "PARTNER",
                        "Rider paid by " + e.get("method"),
                        "Payout #" + e.get("payout_id") + ": ₹" + e.get("payout_amount")
                                + " for " + e.get("deliveries") + " deliveries", true));
            }
        }
        rider.put("_logged", logged);
        return rider;
    }

    private static Map<String, Object> event(LocalDateTime utc, String source, String actor,
                                             String title, String detail, boolean recorded) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", ist(utc));
        m.put("source", source);
        m.put("actor", actor);
        m.put("title", title);
        m.put("detail", detail);
        m.put("recorded", recorded);
        return m;
    }

    private static String title(OrderEvent e) {
        return switch (e.getType()) {
            case PLACED -> "Order placed";
            case SENT_TO_RIDERS -> "Sent to riders";
            case INSTRUCTIONS -> "Instructions changed";
            case ITEM -> "Item " + itemWord(e.getToStatus());
            case STATUS -> switch (e.getToStatus()) {
                case "PREPARING" -> "Accepted — preparing";
                case "READY" -> "Marked ready";
                case "SERVED" -> "Marked served";
                case "CANCELLED" -> "Cancelled";
                case "ASSIGNED" -> "Rider assigned";
                case "ACCEPTED" -> "Rider accepted";
                case "PICKED_UP" -> "Picked up";
                case "DELIVERED" -> "Delivered";
                default -> "Status → " + e.getToStatus();
            } + (e.getFromStatus() != null ? " (was " + e.getFromStatus() + ")" : "");
        };
    }

    private static String itemWord(String s) {
        if ("READY".equals(s)) return "ready";
        if ("SERVED".equals(s)) return "served";
        if ("NEW".equals(s)) return "reset to new";
        return s;
    }

    private static String placedSummary(Order o) {
        StringBuilder sb = new StringBuilder("₹" + rupees(o.getOrderAmount()) + " · " + o.getPaymentMethod());
        if (o.getPromoCode() != null) sb.append(" · promo ").append(o.getPromoCode());
        if (o.getOrderType() == OrderType.DINE_IN) sb.append(" · ").append(o.getDeliveryAddress());
        else if (o.getDeliveryCharge() != null) sb.append(" · delivery ₹").append(rupees(o.getDeliveryCharge()));
        return sb.toString();
    }

    private static String rupees(Double v) {
        if (v == null) return "0";
        return v == Math.floor(v) ? String.valueOf(v.longValue()) : String.format("%.2f", v);
    }

    private static LocalDateTime utc(String s) {
        return s == null ? null : LocalDateTime.parse(s, SQL);
    }

    private static String ist(LocalDateTime utc) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(IST).format(OUT);
    }
}
