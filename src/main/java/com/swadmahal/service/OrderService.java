package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;

import com.swadmahal.dto.OrderItemRequest;
import com.swadmahal.dto.OrderResponse;
import com.swadmahal.dto.PlaceOrderRequest;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderEvent;
import com.swadmahal.model.OrderItem;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.MenuItemRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PromoCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final FcmService fcmService;
    private final MenuService menuService;
    private final MenuItemRepository menuItemRepo;
    private final PromoCodeRepository promoCodeRepo;
    private final PromoEligibility promoEligibility;
    private final ProfitFloor profitFloor;
    private final ReferralService referralService;
    private final RestTemplate restTemplate;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final DeliveryChargeService deliveryChargeService;
    private final OutletService outletService;
    private final OrderEventService orderEventService;
    private final FreebieService freebieService;

    private static final long RIDER_BROADCAST_BASE_DELAY_SECONDS = 120;

    @Value("${restaurant.name:Swadmahal}")
    private String defaultRestaurantName;

    @Value("${restaurant.address:Swadmahal, Kolkata}")
    private String defaultRestaurantAddress;

    @Value("${restaurant.pickup.latitude:22.8875596}")
    private Double defaultPickupLatitude;

    @Value("${restaurant.pickup.longitude:88.0001278}")
    private Double defaultPickupLongitude;

    @Value("${rider.backend.url}")
    private String riderBackendUrl;

    @Value("${razorpay.key-id}")
    private String razorpayKeyId;

    @Value("${razorpay.key-secret}")
    private String razorpayKeySecret;

    public String placeOrder(PlaceOrderRequest request) {
        return placeOrder(request, null);
    }

    /**
     * @param authenticatedPhone phone from the customer's login token, if any —
     *                           invite points are only spent for their owner.
     */
    @Transactional
    public String placeOrder(PlaceOrderRequest request, String authenticatedPhone) {
        if ("Razorpay".equals(request.getPaymentMethod())) {
            verifyRazorpaySignature(request);
        }

        String orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        OrderType orderType = request.getOrderType() != null ? request.getOrderType() : OrderType.ONLINE;
        boolean isDineIn = orderType == OrderType.DINE_IN;
        boolean reviewer = RiderOtpService.REVIEWER_PHONE.equals(request.getMobileNumber());
        if (!isDineIn && !outletService.isOpenFor(request.getMobileNumber())) {
            throw new IllegalStateException(outletService.closedMessage());
        }

        Order order = new Order();
        order.setOrderId(orderId);
        if (!isDineIn) {
            order.setPickupOtp(fourDigitCode());
            order.setDeliveryOtp(fourDigitCode());
        }
        order.setOrderType(orderType);
        order.setMobileNumber(request.getMobileNumber() != null ? request.getMobileNumber() : "WALK-IN");
        order.setCustomerName(request.getCustomerName());
        order.setOrderAmount(request.getTotalAmount());
        order.setSavings(request.getSavings());
        order.setPaymentMethod(request.getPaymentMethod() != null ? request.getPaymentMethod() : (isDineIn ? "Pay at Counter" : "Cash on Delivery"));
        order.setRazorpayOrderId(request.getRazorpayOrderId());
        order.setRazorpayPaymentId(request.getRazorpayPaymentId());

        if (isDineIn) {
            order.setTableNumber(request.getTableNumber());
            order.setDeliveryAddress(request.getTableNumber() != null
                    ? "Table " + request.getTableNumber()
                    : "Counter / No table");
            order.setOrderStatus(OrderStatus.NEW);
        } else {
            order.setDeliveryFee(deliveryChargeService.riderBaseFee());
            order.setDeliveryAddress(request.getDeliveryAddress());
            order.setDeliveryLatitude(request.getDeliveryLatitude());
            order.setDeliveryLongitude(request.getDeliveryLongitude());
            // Distance-based customer delivery charge — always computed here,
            // never taken from the client. Addresses without a pinned
            // location can't be measured, so they aren't charged.
            if (request.getDeliveryLatitude() != null && request.getDeliveryLongitude() != null) {
                DeliveryChargeService.Quote quote = deliveryChargeService.quote(
                        request.getDeliveryLatitude(), request.getDeliveryLongitude(), reviewer);
                if (!quote.serviceable()) {
                    throw new IllegalStateException(deliveryChargeService.notServiceableMessage());
                }
                order.setDeliveryDistanceKm(quote.distanceKm());
                order.setDeliveryCharge(quote.deliveryCharge());
                // Rider is paid on the same road distance the customer was quoted.
                double riderKm = quote.distanceKm();
                order.setDeliveryFee(deliveryChargeService.riderFeeFor(riderKm));
                log.info("Rider fee ₹{} for {} km by road", order.getDeliveryFee(), riderKm);
            } else {
                order.setDeliveryCharge(0.0);
                log.warn("Order has no delivery coordinates — delivery charge set to 0");
            }
            order.setRestaurantName(request.getRestaurantName() != null ? request.getRestaurantName() : defaultRestaurantName);
            order.setRestaurantAddress(request.getRestaurantAddress() != null ? request.getRestaurantAddress() : defaultRestaurantAddress);
            order.setPickupLatitude(request.getPickupLatitude() != null ? request.getPickupLatitude() : defaultPickupLatitude);
            order.setPickupLongitude(request.getPickupLongitude() != null ? request.getPickupLongitude() : defaultPickupLongitude);
            order.setOrderStatus(OrderStatus.PENDING);
        }

        List<OrderItem> items = request.getItems().stream().map(req -> {
            OrderItem item = new OrderItem();
            item.setOrder(order);
            item.setProductId(req.getProductId());
            item.setProductName(req.getProductName());
            item.setQuantity(req.getQuantity());
            item.setOutletId(menuService.outletOf(req.getProductId()));
            item.setItemStatus("NEW");
            // Online orders always leave as a parcel; dine-in items can be TABLE or PARCEL
            item.setDeliveryType(!isDineIn || "PARCEL".equals(req.getDeliveryType()) ? "PARCEL" : "TABLE");

            // Use DB price if available — ignore client-supplied price to prevent tampering
            String unavailable = menuService.unavailableItemName(req.getProductId(), !isDineIn);
            if (unavailable != null) {
                throw new IllegalStateException(unavailable + (isDineIn
                        ? " is only available for online orders."
                        : " isn't available for delivery. Please remove it from your cart."));
            }
            Integer dbPrice = menuService.effectivePrice(req.getProductId(), !isDineIn);
            double unitPrice = dbPrice != null ? dbPrice.doubleValue() : req.getUnitPrice();
            item.setUnitPrice(unitPrice);
            item.setTotalPrice(unitPrice * req.getQuantity());
            Integer mrp = menuService.priceBeforeDiscount(req.getProductId(), !isDineIn);
            item.setUnitMrp(mrp != null ? Math.max(mrp.doubleValue(), unitPrice) : unitPrice);
            item.setUnitPacking(isDineIn ? 0.0 : (double) menuService.packingCharge(req.getProductId()));

            // Snapshot cost at order time — a later cost-price edit must not
            // retroactively change profit on this order.
            Integer costPrice = menuService.costPrice(req.getProductId());
            if (costPrice != null) {
                item.setUnitCost(costPrice.doubleValue());
                item.setTotalCost(costPrice.doubleValue() * req.getQuantity());
            }
            return item;
        }).collect(Collectors.toList());

        // Recalculate total from server-side prices (ignore client value)
        double serverTotal = items.stream().mapToDouble(OrderItem::getTotalPrice).sum();

        if (!isDineIn) {
            int minOrder = outletService.minOrderFor(request.getMobileNumber());
            if (serverTotal < minOrder) {
                throw new IllegalStateException(OutletService.minOrderMessage(minOrder));
            }
        }

        // Long-distance fee: a small basket from far away that can't make the
        // minimum profit even at full price pays a bit more delivery instead
        // (only apps that show it in the cart; the rider's pay is unchanged).
        if (!isDineIn && Boolean.TRUE.equals(request.getShowsLongDistanceFee()) && order.getDeliveryDistanceKm() != null) {
            List<ProfitFloor.Line> feeLines = items.stream()
                    .map(it -> new ProfitFloor.Line(it.getProductId(), it.getQuantity(), it.getUnitPrice())).toList();
            double charge = order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0.0;
            int fee = profitFloor.extraCharge(feeLines, order.getDeliveryDistanceKm(), charge,
                    profitFloor.stage(order.getMobileNumber()));
            if (fee > 0) {
                order.setDeliveryCharge(charge + fee);
                order.setLongDistanceFee((double) fee);
                log.info("Order {} long-distance fee ₹{}", orderId, fee);
            }
        }

        // Promo code discount — validated and applied server-side so it can't
        // be spoofed by the client. ONLINE (delivery) orders only; a
        // firstOrderOnly code additionally requires the mobile number to have
        // no prior orders at all. "WALK-IN" (unset mobile, used for dine-in)
        // never qualifies for a firstOrderOnly code since it isn't a real
        // customer identity.
        double promoSavings = 0.0;
        double deliveryWaived = 0.0;
        if (!isDineIn && request.getPromoCode() != null && !request.getPromoCode().isBlank()) {
            // Same rules as the cart preview (expiry, uses, minimum, first order);
            // a personal (Promobot) code also needs the owner's own login.
            // ₹ per outlet, for codes that count only one outlet's items (AI offers).
            Map<String, Double> outletTotals = new java.util.HashMap<>();
            for (OrderItem it : items) {
                outletTotals.merge(it.getOutletId() == null ? "swadmahal" : it.getOutletId(), it.getTotalPrice(), Double::sum);
            }
            PromoCode appliedPromo = promoCodeRepo.findByCodeIgnoreCaseAndActiveTrue(request.getPromoCode().trim())
                    .filter(promo -> promoEligibility.reject(promo, order.getMobileNumber(), serverTotal, outletTotals) == null)
                    .filter(promo -> promo.getPhone() == null || promo.getPhone().equals(authenticatedPhone))
                    .orElse(null);
            // Profit floor: the code may give at most what keeps this order at
            // the floor for this customer (first order / early orders / regular)
            // after food cost and the rider pay the delivery charge doesn't
            // cover — exact here: real items and road distance.
            List<ProfitFloor.Line> lines = items.stream()
                    .map(it -> new ProfitFloor.Line(it.getProductId(), it.getQuantity(), it.getUnitPrice())).toList();
            PromoEligibility.Cart cart = new PromoEligibility.Cart(serverTotal, outletTotals,
                    order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0.0, lines, order.getDeliveryDistanceKm(),
                    profitFloor.stage(order.getMobileNumber()));
            double allowance = appliedPromo == null ? 0 : Math.max(0, promoEligibility.allowance(appliedPromo, cart));
            if (appliedPromo != null && allowance <= 0) appliedPromo = null;
            if (appliedPromo != null) {
                if (Boolean.TRUE.equals(appliedPromo.getFreeDelivery())) {
                    // Waive the customer's delivery charge (capped when capRupees > 0).
                    // The rider's deliveryFee payout is separate and unchanged.
                    double charge = order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0.0;
                    deliveryWaived = appliedPromo.getCapRupees() > 0 ? Math.min(charge, appliedPromo.getCapRupees()) : charge;
                    deliveryWaived = Math.min(deliveryWaived, Math.floor(allowance));
                    order.setDeliveryCharge(charge - deliveryWaived);
                    if (deliveryWaived > 0) order.setDeliveryChargeWaived(deliveryWaived);
                } else {
                    double base = PromoEligibility.scoped(appliedPromo, serverTotal, outletTotals);
                    double uncapped = base * appliedPromo.getDiscountPercent() / 100.0;
                    promoSavings = Math.min(Math.min(uncapped, appliedPromo.getCapRupees()), Math.floor(allowance));
                }
                order.setPromoCode(appliedPromo.getCode());
                order.setPromoSource(appliedPromo.getSource());
                order.setPromoDiscount(promoSavings + deliveryWaived);
            }
        }
        // Invite & earn: ₹ off a referred customer's first order, then any
        // points they choose to spend — both on food only, never below ₹0.
        double referralDiscount = 0.0;
        int pointsRedeemed = 0;
        String phone = order.getMobileNumber();
        if (!isDineIn && phone != null && !"WALK-IN".equals(phone)) {
            referralDiscount = Math.min(referralService.firstOrderDiscount(phone), serverTotal - promoSavings);
            Integer wanted = request.getPointsToRedeem();
            if (wanted != null && wanted > 0 && phone.equals(authenticatedPhone)) {
                pointsRedeemed = referralService.redeem(phone, orderId, wanted,
                        serverTotal - promoSavings - referralDiscount);
            }
        }
        if (referralDiscount > 0) order.setReferralDiscount(referralDiscount);
        if (pointsRedeemed > 0) order.setPointsRedeemed(pointsRedeemed);

        // Freebies: free items this order qualifies for, added as ₹0 lines.
        if (!isDineIn) {
            boolean firstOrder = phone != null && !"WALK-IN".equals(phone)
                    && orderRepository.findByMobileNumberOrderByOrderDateDesc(phone).isEmpty();
            try {
                freebieService.apply(order, items, firstOrder, request.getFreebieIds());
            } catch (Exception e) {
                log.warn("[Freebie] skipped for {}: {}", orderId, e.toString());
            }
        }
        double freebieValue = order.getFreebieValue() != null ? order.getFreebieValue() : 0.0;

        order.setOrderAmount(serverTotal - promoSavings - referralDiscount - pointsRedeemed);
        order.setSavings((request.getSavings() != null ? request.getSavings() : 0.0) + promoSavings + deliveryWaived
                + referralDiscount + pointsRedeemed + freebieValue);

        if (!isDineIn) {
            // Packaging = per-item packing + the flat per-order packaging charge;
            // platform fee is flat per order. Both set in the partner app (0 = none).
            MenuConfig fees = menuService.getConfig();
            double packing = items.stream()
                    .mapToDouble(i -> (i.getUnitPacking() != null ? i.getUnitPacking() : 0.0) * i.getQuantity()).sum()
                    + fees.getPackagingChargePerOrder();
            order.setPackingCharge(packing);
            order.setPlatformFee((double) fees.getPlatformFee());
        }

        if ("Razorpay".equals(request.getPaymentMethod())) {
            verifyRazorpayAmount(request.getRazorpayOrderId(), order.getOrderAmount()
                    + (order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0.0)
                    + (order.getPackingCharge() != null ? order.getPackingCharge() : 0.0)
                    + (order.getPlatformFee() != null ? order.getPlatformFee() : 0.0));
        }

        order.setInstructions(request.getInstructions());
        order.setItems(items);

        // The store-review test login (9999999999) may order from anywhere, any time, so
        // reviewers can try the app — but its orders never go to real riders.
        boolean testOrder = RiderOtpService.REVIEWER_PHONE.equals(request.getMobileNumber());
        if (!isDineIn && !testOrder) {
            // Rider assignment shouldn't fire the instant the order is placed — the
            // kitchen hasn't even started preparing. Wait a flat 2 minutes so the
            // kitchen has time to actually start before riders are alerted. If the
            // kitchen marks the order READY before this timer elapses (e.g. a quick
            // item like biryani), updateStatus() below broadcasts immediately
            // instead of waiting out the rest of this timer.
            order.setRiderBroadcastAt(LocalDateTime.now().plusSeconds(RIDER_BROADCAST_BASE_DELAY_SECONDS));
        }

        orderRepository.save(order);
        orderEventService.record(orderId, OrderEvent.Type.PLACED,
                isDineIn && "WALK-IN".equals(order.getMobileNumber()) ? OrderEvent.Actor.PARTNER : OrderEvent.Actor.CUSTOMER,
                null, order.getOrderStatus().name(), placedDetail(order, items));

        log.info("Order placed: {} for mobile: {}", orderId, request.getMobileNumber());

        // Push notification to partner app
        String arrivalTime = order.getOrderDate()
                .atZone(java.time.ZoneId.of("UTC"))
                .withZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"));
        String notifTitle = isDineIn
                ? "🍽️ New Table Order — Table " + request.getTableNumber()
                : "📦 New Order — " + request.getCustomerName();
        String notifBody = items.size() + " item(s) · ₹" + (int) serverTotal + " · " + arrivalTime
                + (isDineIn ? " · Table " + request.getTableNumber() : " · " + request.getMobileNumber());
        if (!testOrder) fcmService.sendToPartner(notifTitle, notifBody); // no chime for review test orders

        // Rider broadcast is delayed — see riderBroadcastAt above — and fired
        // later by RiderAssignmentScheduler, not here.

        return orderId;
    }

    /**
     * Finds PENDING orders whose delayed rider-broadcast time has arrived and
     * hands each to swadmahal-rider. Called by RiderAssignmentScheduler.
     */
    @Transactional
    public void processDueRiderBroadcasts() {
        List<Order> due = orderRepository.findDueForRiderBroadcast(LocalDateTime.now());
        for (Order order : due) {
            broadcastToRiders(order);
            orderRepository.markRiderBroadcastSent(order.getId());
        }
    }

    /**
     * Hands the order to swadmahal-rider, which broadcasts it to every available
     * rider within radius — first to accept wins. Non-fatal on failure: the order
     * still exists and can be picked up by a later manual retry or by staff.
     */
    private void broadcastToRiders(Order order) {
        try {
            // Plain HashMap, not Map.of/Map.entry — several of these fields can be
            // null for an ONLINE order and both of those factories throw NPE on a
            // null value.
            Map<String, Object> body = new java.util.HashMap<>();
            body.put("swadmahalOrderId", order.getOrderId());
            body.put("restaurantName", order.getRestaurantName());
            body.put("restaurantAddress", order.getRestaurantAddress());
            body.put("pickupLatitude", order.getPickupLatitude());
            body.put("pickupLongitude", order.getPickupLongitude());
            body.put("customerName", order.getCustomerName());
            body.put("customerPhone", order.getMobileNumber());
            body.put("deliveryAddress", order.getDeliveryAddress());
            body.put("deliveryLatitude", order.getDeliveryLatitude());
            body.put("deliveryLongitude", order.getDeliveryLongitude());
            // What the customer pays in total (food + delivery + packing) — the
            // rider collects this on cash orders.
            body.put("orderAmount", order.getOrderAmount()
                    + (order.getDeliveryCharge() != null ? order.getDeliveryCharge() : 0.0)
                    + (order.getPackingCharge() != null ? order.getPackingCharge() : 0.0)
                    + (order.getPlatformFee() != null ? order.getPlatformFee() : 0.0));
            body.put("deliveryFee", order.getDeliveryFee());
            restTemplate.postForObject(riderBackendUrl + "/api/internal/orders/assign", body, Map.class);
            log.info("[Riders] Broadcast requested for order {}", order.getOrderId());
            orderEventService.record(order.getOrderId(), OrderEvent.Type.SENT_TO_RIDERS, OrderEvent.Actor.SYSTEM,
                    null, null, "Rider pay ₹" + rupees(order.getDeliveryFee()));
        } catch (Exception e) {
            log.warn("[Riders] Broadcast failed for order {}: {}", order.getOrderId(), e.getMessage());
            orderEventService.record(order.getOrderId(), OrderEvent.Type.SENT_TO_RIDERS, OrderEvent.Actor.SYSTEM,
                    null, null, "Failed to reach the rider service: " + e.getMessage());
        }
    }

    /** "2 items · ₹340 · Razorpay · promo FREEDEL · delivery ₹0 (6.6 km)" for the PLACED audit event. */
    private static String placedDetail(Order order, List<OrderItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append(items.stream().mapToInt(OrderItem::getQuantity).sum()).append(" item(s) · ₹")
                .append(rupees(order.getOrderAmount())).append(" · ").append(order.getPaymentMethod());
        if (order.getPromoCode() != null) sb.append(" · promo ").append(order.getPromoCode());
        if (order.getReferralDiscount() != null) sb.append(String.format(" · friend code -₹%.0f", order.getReferralDiscount()));
        if (order.getPointsRedeemed() != null) sb.append(" · ").append(order.getPointsRedeemed()).append(" points");
        if (order.getOrderType() == OrderType.DINE_IN) {
            sb.append(" · ").append(order.getDeliveryAddress());
        } else {
            sb.append(" · delivery ₹").append(rupees(order.getDeliveryCharge()));
            if (order.getDeliveryDistanceKm() != null) {
                sb.append(String.format(" (%.1f km)", order.getDeliveryDistanceKm()));
            }
        }
        return sb.toString();
    }

    private static String rupees(Double v) {
        if (v == null) return "0";
        return v == Math.floor(v) ? String.valueOf(v.longValue()) : String.format("%.2f", v);
    }

    public List<OrderResponse> getOrdersByMobile(String mobileNumber) {
        return orderRepository.findByMobileNumberOrderByOrderDateDesc(mobileNumber)
                .stream()
                .map(OrderResponse::from)
                .collect(Collectors.toList());
    }

    public OrderResponse getOrder(String orderId) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        return OrderResponse.from(order, computePrepTime(order));
    }

    @Transactional
    public OrderItem updateItemStatus(String orderId, Long itemId, String status) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        OrderItem item = order.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
        if (!Set.of("NEW", "READY", "SERVED").contains(status))
            throw new IllegalArgumentException("Invalid item status: " + status);
        String from = item.getItemStatus();
        item.setItemStatus(status);
        orderRepository.save(order);
        orderEventService.record(orderId, OrderEvent.Type.ITEM, OrderEvent.Actor.PARTNER, from, status,
                item.getProductName() + " ×" + item.getQuantity());
        log.info("[Order] Item {} in order {} → {}", itemId, orderId, status);
        return item;
    }

    // Kitchen dashboard — all active orders (dine-in + online), oldest first
    public List<OrderResponse> getActiveOrders() {
        return orderRepository.findActiveOrders()
                .stream()
                .map(o -> {
                    OrderResponse res = OrderResponse.from(o, computePrepTime(o));
                    if (o.getOrderType() == OrderType.ONLINE && o.getMobileNumber() != null
                            && o.getOrderDate() != null && !"WALK-IN".equals(o.getMobileNumber())) {
                        res.setCustomerOrderNumber((int) orderRepository
                                .countByMobileNumberAndOrderDateLessThanEqual(o.getMobileNumber(), o.getOrderDate()));
                    }
                    return res;
                })
                .collect(Collectors.toList());
    }

    /** Return codes of cancelled orders on a day, by order id — for the partner app only. */
    public java.util.Map<String, String> returnOtps(java.time.LocalDate day) {
        java.util.Map<String, String> codes = new java.util.HashMap<>();
        for (OrderResponse r : getCancelledOrdersByDate(day)) {
            orderRepository.findByOrderId(r.getOrderId())
                    .map(Order::getReturnOtp)
                    .ifPresent(code -> codes.put(r.getOrderId(), code));
        }
        return codes;
    }

    /**
     * Tells the rider backend an online order was cancelled: a rider who
     * hasn't picked it up yet is released; one who has is told to bring the
     * food back. Best effort — a failure is logged, not thrown.
     */
    private void notifyRiderBackendCancelled(String orderId) {
        try {
            restTemplate.postForObject(riderBackendUrl + "/api/internal/orders/" + orderId + "/cancelled",
                    java.util.Map.of(), java.util.Map.class);
        } catch (Exception e) {
            log.warn("Could not tell the rider backend order {} was cancelled: {}", orderId, e.getMessage());
        }
    }

    /** Pickup codes of the active orders, by order id — for the partner app only. */
    public java.util.Map<String, String> activePickupOtps() {
        java.util.Map<String, String> codes = new java.util.HashMap<>();
        for (Order o : orderRepository.findActiveOrders()) {
            if (o.getPickupOtp() != null) codes.put(o.getOrderId(), o.getPickupOtp());
        }
        return codes;
    }

    /** The delivery code, if {@code phone} is the customer who placed the order. */
    public String deliveryOtpFor(String orderId, String phone) {
        if (phone == null) return null;
        return orderRepository.findByOrderId(orderId)
                .filter(o -> phone.equals(o.getMobileNumber()))
                .map(Order::getDeliveryOtp)
                .orElse(null);
    }

    private static final java.security.SecureRandom OTP_RANDOM = new java.security.SecureRandom();

    static String fourDigitCode() {
        return String.format("%04d", OTP_RANDOM.nextInt(10000));
    }

    // Active dine-in orders only
    public List<OrderResponse> getActiveDineInOrders() {
        return orderRepository.findActiveOrdersByType(OrderType.DINE_IN)
                .stream()
                .map(o -> OrderResponse.from(o, computePrepTime(o)))
                .collect(Collectors.toList());
    }

    // Today's orders for a specific table
    public List<OrderResponse> getTableOrders(Integer tableNumber) {
        return orderRepository.findTodayOrdersByTable(tableNumber)
                .stream()
                .map(o -> OrderResponse.from(o, computePrepTime(o)))
                .collect(Collectors.toList());
    }

    public List<OrderResponse> getServedOrdersByDate(LocalDate date) {
        Set<OrderStatus> terminal = Set.of(OrderStatus.SERVED, OrderStatus.DELIVERED);
        return orderRepository.findByDate(date)
                .stream()
                .filter(o -> terminal.contains(o.getOrderStatus()))
                .sorted((a, b) -> b.getOrderDate().compareTo(a.getOrderDate()))
                .map(o -> OrderResponse.from(o, 0))
                .collect(Collectors.toList());
    }

    public List<OrderResponse> getCancelledOrdersByDate(LocalDate date) {
        return orderRepository.findByDate(date)
                .stream()
                .filter(o -> o.getOrderStatus() == OrderStatus.CANCELLED)
                .sorted((a, b) -> b.getOrderDate().compareTo(a.getOrderDate()))
                .map(o -> OrderResponse.from(o, 0))
                .collect(Collectors.toList());
    }

    /** Sums (prepTimeMinutes * quantity) for all items in the order. Defaults to 10 min per item if not found. */
    private int computePrepTime(Order order) {
        if (order.getItems() == null) return 0;
        return order.getItems().stream().mapToInt(item -> {
            int prep = menuItemRepo.findById(item.getProductId())
                    .map(m -> m.getPrepTimeMinutes() != null ? m.getPrepTimeMinutes() : 10)
                    .orElse(10);
            return prep * item.getQuantity();
        }).sum();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateStatus(String orderId, OrderStatus status, Long riderId, String riderName, String riderPhone,
                             OrderEvent.Actor actor, String detail) {
        String from = orderEventService.currentStatus(orderId);
        // A cancelled order stays cancelled: a late rider callback must not revive
        // it, nor may staff start preparing an order the customer already
        // cancelled. Checked in the UPDATE itself, so a callback racing the
        // cancellation can't slip through (order #7419, 30 Dec 2026).
        int rows = status == OrderStatus.CANCELLED
                ? orderRepository.updateStatusDirect(orderId, status.name(), riderId, riderName, riderPhone, LocalDateTime.now())
                : orderRepository.updateStatusUnlessCancelled(orderId, status.name(), riderId, riderName, riderPhone, LocalDateTime.now());
        if (rows == 0) {
            if (orderEventService.currentStatus(orderId) == null) throw new IllegalArgumentException("Order not found: " + orderId);
            log.warn("Order {} is cancelled — ignoring {} update to {}", orderId, actor, status);
            if (actor == OrderEvent.Actor.RIDER) return;
            throw new IllegalStateException("This order was cancelled and can't be changed.");
        }
        if (status == OrderStatus.CANCELLED && actor == OrderEvent.Actor.RIDER) {
            // The rider backend cancels only when no delivery partner took the order in time.
            jdbc.update("UPDATE orders SET cancelled_by = 'NO_RIDER', cancel_reason = ? WHERE order_id = ? AND cancelled_by IS NULL",
                    "No delivery partner was available", orderId);
        }
        log.info("Order {} status updated to {}", orderId, status);
        orderEventService.record(orderId, OrderEvent.Type.STATUS, actor, from, status.name(), detail);

        // Order was just accepted/rejected — it's no longer NEW/PENDING, so the
        // alert ringing on every OTHER partner device (whichever staff member
        // didn't act on it) needs to stop immediately, not just on that device.
        if (status == OrderStatus.PREPARING || status == OrderStatus.ASSIGNED || status == OrderStatus.CANCELLED) {
            fcmService.silenceAll();
        }

        if (status == OrderStatus.READY || status == OrderStatus.PICKED_UP || status == OrderStatus.DELIVERED) {
            orderRepository.findByOrderId(orderId).ifPresent(order -> {
                if (order.getOrderType() == OrderType.ONLINE) {
                    orderRepository.updateItemStatusForOrder(orderId,
                            status == OrderStatus.DELIVERED ? "SERVED" : "READY");
                }
            });
        }

        // Kitchen marked the order ready — if it's a quick item (e.g. biryani)
        // that finished before the base 2-minute broadcast timer elapsed, don't
        // make the rider wait out the rest of that timer; broadcast now instead.
        if (status == OrderStatus.READY) {
            orderRepository.findByOrderId(orderId).ifPresent(order -> {
                if (order.getOrderType() == OrderType.ONLINE && !order.isRiderBroadcastSent()
                        && !RiderOtpService.REVIEWER_PHONE.equals(order.getMobileNumber())) {
                    broadcastToRiders(order);
                    orderRepository.markRiderBroadcastSent(order.getId());
                    log.info("Order {} marked READY early — broadcasting to riders immediately", orderId);
                }
            });
        }
    }

    /**
     * A rider declined the order before pickup (rider backend callback). The
     * rider comes off the order everywhere, the order goes back to where the
     * kitchen had it (Preparing / Ready) so staff can carry on, and the
     * rider backend offers it to another rider, whose ASSIGNED callback then
     * fills the rider in again. Ignored if the order has already moved on
     * (picked up, cancelled, or another rider is on it now).
     *
     * @return true if the order was changed
     */
    @Transactional
    public boolean riderDeclined(String orderId, Long riderId, String riderName) {
        var rows = jdbc.queryForList(
                "SELECT order_status, rider_id, rider_name FROM orders WHERE order_id = ? FOR UPDATE", orderId);
        if (rows.isEmpty()) throw new IllegalArgumentException("Order not found: " + orderId);
        var r = rows.get(0);
        String status = String.valueOf(r.get("order_status"));
        Long current = r.get("rider_id") instanceof Number n ? n.longValue() : null;
        if (!"ASSIGNED".equals(status) && !"ACCEPTED".equals(status)) {
            log.info("Order {} is {} — ignoring rider {} declining", orderId, status, riderId);
            return false;
        }
        if (riderId != null && current != null && !riderId.equals(current)) {
            log.info("Order {} is with rider {} now — ignoring rider {} declining", orderId, current, riderId);
            return false;
        }
        String name = riderName != null && !riderName.isBlank() ? riderName : (String) r.get("rider_name");
        String back = kitchenStatusBeforeRider(orderId);
        jdbc.update("UPDATE orders SET order_status = ?, rider_id = NULL, rider_name = NULL, rider_phone = NULL, "
                + "assigned_at = NULL, previous_rider_name = ?, rider_declined_at = ? WHERE order_id = ?",
                back, name, LocalDateTime.now(), orderId);
        String who = name != null && !name.isBlank() ? name : "The rider";
        orderEventService.record(orderId, OrderEvent.Type.STATUS, OrderEvent.Actor.RIDER, status, back,
                who + " declined — finding another rider");
        fcmService.sendReminderToPartner("🛵 Rider changed",
                who + " declined order " + orderId + ". Finding another rider.");
        log.info("Order {}: rider {} declined, back to {}", orderId, riderId, back);
        return true;
    }

    /** Where the kitchen had the order before a rider was put on it. */
    String kitchenStatusBeforeRider(String orderId) {
        var s = jdbc.queryForList("SELECT to_status FROM order_events WHERE order_id = ? AND type = 'STATUS' "
                + "AND to_status IN ('PENDING', 'PREPARING', 'READY') ORDER BY id DESC LIMIT 1", String.class, orderId);
        return s.isEmpty() ? "PREPARING" : s.get(0);
    }

    private static final long CANCEL_WINDOW_SECONDS = 60;

    /**
     * Customer-initiated cancellation — allowed only within 60 seconds of
     * placing the order, regardless of what the kitchen/rider has done in
     * that window (explicitly: even if already PREPARING/ASSIGNED, the
     * customer can still cancel if still inside the 60s). Notifies the
     * partner app the same way other status changes do, so staff see the
     * order shouldn't be made/sent.
     */
    @Transactional
    public void cancelOrder(String orderId) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));

        if (order.getOrderStatus() == OrderStatus.CANCELLED) {
            throw new IllegalStateException("Order already cancelled");
        }
        if (order.getOrderStatus() == OrderStatus.DELIVERED || order.getOrderStatus() == OrderStatus.SERVED) {
            throw new IllegalStateException("Order already completed — cannot cancel");
        }

        long secondsSincePlaced = java.time.Duration.between(order.getOrderDate(), LocalDateTime.now()).getSeconds();
        if (secondsSincePlaced > CANCEL_WINDOW_SECONDS) {
            throw new IllegalStateException("Cancellation window has passed");
        }

        // Saved before the status change: updateStatus writes the status with a
        // direct UPDATE, which a later save of this entity would undo.
        order.setCancelledBy("CUSTOMER");
        order.setCancelReason("Cancelled by the customer");
        orderRepository.saveAndFlush(order);
        updateStatus(orderId, OrderStatus.CANCELLED, null, null, null, OrderEvent.Actor.CUSTOMER,
                "Cancelled by the customer within the cancel window");
        fcmService.sendToPartner("❌ Order cancelled", "Customer cancelled order " + orderId + " — do not prepare/send.");
        if (order.getOrderType() == OrderType.ONLINE) notifyRiderBackendCancelled(orderId);
        log.info("Order {} cancelled by customer within cancel window", orderId);
    }

    /**
     * Restaurant-initiated cancellation from the partner app. Unlike the
     * customer path there's no time window, but completed orders can't be
     * cancelled. For ONLINE orders the customer is told (push, SMS
     * fallback) — dine-in customers are at the table and hear it from staff.
     */
    @Transactional
    public void cancelByRestaurant(String orderId, String reason) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));

        if (order.getOrderStatus() == OrderStatus.CANCELLED) {
            throw new IllegalStateException("Order already cancelled");
        }
        if (order.getOrderStatus() == OrderStatus.DELIVERED || order.getOrderStatus() == OrderStatus.SERVED) {
            throw new IllegalStateException("Order already completed — cannot cancel");
        }

        boolean pickedUp = order.getOrderStatus() == OrderStatus.PICKED_UP;
        // The rider has the food — they can only close the trip by bringing it
        // back and entering the return code, which staff give them at the counter.
        // Saved before the status change: updateStatus writes the status with
        // a direct UPDATE, which a later save of this entity would undo.
        if (pickedUp) order.setReturnOtp(fourDigitCode());
        order.setCancelledBy("RESTAURANT");
        order.setCancelReason(reason != null && !reason.isBlank() ? reason.trim() : "Cancelled by the restaurant");
        orderRepository.saveAndFlush(order);
        updateStatus(orderId, OrderStatus.CANCELLED, null, null, null, OrderEvent.Actor.PARTNER,
                reason != null && !reason.isBlank() ? "Reason: " + reason.trim() : "No reason given");
        log.info("Order {} cancelled by restaurant (reason: {})", orderId, reason);
        if (pickedUp) {
            orderEventService.record(orderId, OrderEvent.Type.STATUS, OrderEvent.Actor.SYSTEM, null, null,
                    "Rider must return the food — return code issued");
        }
        if (order.getOrderType() == OrderType.ONLINE) notifyRiderBackendCancelled(orderId);

        if (order.getOrderType() == OrderType.ONLINE) {
            String body = "Sorry, your order " + orderId + " has been cancelled by the restaurant"
                    + (reason != null && !reason.isBlank() ? ": " + reason.trim() : ".")
                    + " If you paid online, the amount will be refunded.";
            boolean notified = fcmService.notifyCustomer(order.getMobileNumber(), "Order cancelled", body);
            log.info("Order {} cancellation — customer {} notified: {}", orderId, order.getMobileNumber(), notified);
        }
    }

    @Transactional
    public void updateInstructions(String orderId, String instructions) {
        Order order = orderRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        String before = order.getInstructions();
        order.setInstructions(instructions);
        orderRepository.save(order);
        orderEventService.record(orderId, OrderEvent.Type.INSTRUCTIONS, OrderEvent.Actor.PARTNER, null, null,
                "\"" + (before == null || before.isBlank() ? "(none)" : before) + "\" → \""
                        + (instructions == null || instructions.isBlank() ? "(none)" : instructions) + "\"");
        log.info("Order {} instructions updated", orderId);
    }

    /**
     * Confirms a Razorpay payment was genuinely authorized by Razorpay and
     * belongs to this checkout, before the food order is ever persisted.
     * Razorpay's documented scheme: HMAC-SHA256 of "{order_id}|{payment_id}"
     * using the account's Key Secret must equal the signature they return.
     */
    /**
     * The signature proves the payment belongs to that Razorpay order, but the
     * Razorpay order's amount was chosen by the app. Check with Razorpay that
     * it was actually paid and covers what this order costs (₹1 rounding slack).
     */
    private void verifyRazorpayAmount(String razorpayOrderId, double payableRupees) {
        try {
            com.razorpay.RazorpayClient client = new com.razorpay.RazorpayClient(razorpayKeyId, razorpayKeySecret);
            com.razorpay.Order rp = client.orders.fetch(razorpayOrderId);
            long paidPaise = ((Number) rp.get("amount_paid")).longValue();
            long duePaise = Math.round(payableRupees * 100);
            if (paidPaise + 100 < duePaise) {
                log.error("[Razorpay] Order {} paid ₹{} but order total is ₹{} — rejecting",
                        razorpayOrderId, paidPaise / 100.0, payableRupees);
                throw new SecurityException("Payment amount doesn't match the order total. "
                        + "If money was deducted it will be refunded — please call us.");
            }
        } catch (com.razorpay.RazorpayException e) {
            log.error("[Razorpay] Could not fetch order {}: {}", razorpayOrderId, e.getMessage());
            throw new SecurityException("Could not confirm your payment with Razorpay. "
                    + "If money was deducted, please call us.");
        }
    }

    private void verifyRazorpaySignature(PlaceOrderRequest request) {
        String orderId = request.getRazorpayOrderId();
        String paymentId = request.getRazorpayPaymentId();
        String signature = request.getRazorpaySignature();
        if (orderId == null || paymentId == null || signature == null) {
            throw new SecurityException("Missing Razorpay payment details");
        }
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    razorpayKeySecret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal((orderId + "|" + paymentId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(signature)) {
                throw new SecurityException("Razorpay signature mismatch — possible tampering");
            }
        } catch (java.security.NoSuchAlgorithmException | java.security.InvalidKeyException e) {
            throw new SecurityException("Could not verify Razorpay signature", e);
        }
    }
}
