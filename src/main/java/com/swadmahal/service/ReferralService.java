package com.swadmahal.service;

import com.swadmahal.model.Customer;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.model.PointsEntry;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.PointsEntryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Invite & earn. Every customer has a code; a new customer who enters a
 * friend's code gets ₹{@value #FRIEND_DISCOUNT} off their first order, and
 * once that order is delivered the friend earns {@value #POINTS_PER_REFERRAL}
 * points (1 point = ₹1). Points are spent on food, at most
 * ₹{@value #MAX_REDEEM_PER_ORDER} per order, oldest first, and lapse after
 * {@value #EXPIRY_DAYS} days. Awards and refunds for cancelled orders are
 * settled by a job every few minutes, so no order-status code path has to
 * know about points.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReferralService {

    public static final int POINTS_PER_REFERRAL = 30;
    public static final int FRIEND_DISCOUNT = 30;
    public static final int MAX_REDEEM_PER_ORDER = 50;
    public static final int EXPIRY_DAYS = 90;
    public static final String SHARE_LINK = "https://sastabazaarcafe.in/app";

    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CustomerRepository customerRepo;
    private final PointsEntryRepository pointsRepo;
    private final OrderRepository orderRepo;

    public record Balance(int available, int expiringSoon) {}

    public record Summary(String code, int points, int expiringSoon, long friendsJoined, long friendsRewarded,
                          boolean canEnterCode, String referredByCode, boolean firstOrderDiscountPending,
                          int pointsPerReferral, int friendDiscount, int maxRedeemPerOrder, int expiryDays,
                          String shareLink, String shareText) {}

    public record AdminRow(String friendPhone, String friendName, String referrerPhone, String referrerName,
                           String referrerCode, LocalDateTime joinedAt, boolean rewarded) {}

    public record AdminSummary(long referrals, long rewarded, int pointsEarned, int pointsRedeemed,
                               List<AdminRow> rows) {}

    // ── Customer side ───────────────────────────────────────────────────────

    @Transactional
    public Summary summary(String phone) {
        Customer c = customer(phone);
        String code = ensureCode(c);
        Balance b = balance(phone);
        long joined = customerRepo.countByReferredBy(phone);
        long rewarded = pointsRepo.findByPhoneOrderByCreatedAtAscIdAsc(phone).stream()
                .filter(e -> e.getType() == PointsEntry.Type.EARN).count();
        String referredByCode = c.getReferredBy() == null ? null
                : customerRepo.findByPhone(c.getReferredBy()).map(Customer::getReferralCode).orElse(null);
        String shareText = "Order tasty food from Swadmahal, Tarakeswar! Use my code " + code
                + " to get ₹" + FRIEND_DISCOUNT + " off your first order. Download the app: " + SHARE_LINK;
        return new Summary(code, b.available(), b.expiringSoon(), joined, rewarded,
                canEnterCode(c), referredByCode, firstOrderDiscount(phone) > 0,
                POINTS_PER_REFERRAL, FRIEND_DISCOUNT, MAX_REDEEM_PER_ORDER, EXPIRY_DAYS, SHARE_LINK, shareText);
    }

    /**
     * Links a new customer to the friend whose code they entered.
     * @throws IllegalArgumentException with a message to show the customer
     */
    @Transactional
    public Summary applyCode(String phone, String code, String deviceId) {
        Customer c = customer(phone);
        if (c.getReferredBy() != null) throw new IllegalArgumentException("You've already used a friend's code.");
        if (!hasNoOrders(phone)) {
            throw new IllegalArgumentException("Friend codes are only for new customers, before their first order.");
        }
        Customer referrer = customerRepo.findByReferralCodeIgnoreCase(code == null ? "" : code.trim())
                .orElseThrow(() -> new IllegalArgumentException("That code doesn't exist. Please check it with your friend."));
        if (referrer.getPhone().equals(phone)) throw new IllegalArgumentException("You can't use your own code.");
        if (deviceId != null && !deviceId.isBlank() && customerRepo.existsByReferralDeviceId(deviceId)) {
            throw new IllegalArgumentException("A friend's code has already been used on this phone.");
        }
        c.setReferredBy(referrer.getPhone());
        c.setReferredAt(LocalDateTime.now());
        c.setReferralDeviceId(deviceId == null || deviceId.isBlank() ? null : deviceId);
        customerRepo.save(c);
        log.info("[Referral] {} joined with {}'s code {}", phone, referrer.getPhone(), referrer.getReferralCode());
        return summary(phone);
    }

    public Balance balance(String phone) {
        return balance(pointsRepo.findByPhoneOrderByCreatedAtAscIdAsc(phone), LocalDateTime.now());
    }

    // ── At order time (called inside OrderService.placeOrder's transaction) ──

    /** ₹ off for a customer who joined with a code and has no earlier (non-cancelled) order. */
    public double firstOrderDiscount(String phone) {
        if (phone == null) return 0;
        Optional<Customer> c = customerRepo.findByPhone(phone);
        if (c.isEmpty() || c.get().getReferredBy() == null) return 0;
        return hasNoOrders(phone) ? FRIEND_DISCOUNT : 0;
    }

    /**
     * Spends up to {@code requested} points on an order (capped at the
     * balance, the per-order limit and what's left to pay) and returns how
     * many were spent.
     */
    public int redeem(String phone, String orderId, int requested, double payable) {
        int points = (int) Math.min(Math.min(requested, MAX_REDEEM_PER_ORDER),
                Math.min(balance(phone).available(), Math.floor(payable)));
        if (points <= 0) return 0;
        PointsEntry e = entry(phone, PointsEntry.Type.REDEEM, -points, "REDEEM:" + orderId);
        e.setOrderId(orderId);
        pointsRepo.save(e);
        log.info("[Referral] {} spent {} points on {}", phone, points, orderId);
        return points;
    }

    // ── Settling awards and refunds ─────────────────────────────────────────

    @Scheduled(fixedDelay = 5 * 60 * 1000, initialDelay = 60 * 1000)
    public void settle() {
        try {
            awardDeliveredReferrals();
            refundCancelledOrders();
        } catch (Exception e) {
            log.error("[Referral] settle failed", e);
        }
    }

    void awardDeliveredReferrals() {
        for (Customer friend : customerRepo.findByReferredByIsNotNull()) {
            String key = "EARN:" + friend.getPhone();
            if (pointsRepo.existsByDedupeKey(key)) continue;
            Optional<Order> delivered = orderRepo.findByMobileNumberOrderByOrderDateDesc(friend.getPhone()).stream()
                    .filter(o -> o.getOrderType() == OrderType.ONLINE && o.getOrderStatus() == OrderStatus.DELIVERED)
                    .findFirst();
            if (delivered.isEmpty()) continue;
            PointsEntry e = entry(friend.getReferredBy(), PointsEntry.Type.EARN, POINTS_PER_REFERRAL, key);
            e.setFriendPhone(friend.getPhone());
            e.setOrderId(delivered.get().getOrderId());
            e.setExpiresAt(LocalDateTime.now().plusDays(EXPIRY_DAYS));
            if (saveOnce(e)) {
                log.info("[Referral] {} earned {} points — {}'s first order delivered",
                        friend.getReferredBy(), POINTS_PER_REFERRAL, friend.getPhone());
            }
        }
    }

    void refundCancelledOrders() {
        for (PointsEntry spent : pointsRepo.findByType(PointsEntry.Type.REDEEM)) {
            String key = "REFUND:" + spent.getOrderId();
            if (pointsRepo.existsByDedupeKey(key)) continue;
            boolean cancelled = orderRepo.findByMobileNumberOrderByOrderDateDesc(spent.getPhone()).stream()
                    .anyMatch(o -> o.getOrderId().equals(spent.getOrderId()) && o.getOrderStatus() == OrderStatus.CANCELLED);
            if (!cancelled) continue;
            PointsEntry e = entry(spent.getPhone(), PointsEntry.Type.REFUND, -spent.getPoints(), key);
            e.setOrderId(spent.getOrderId());
            e.setExpiresAt(LocalDateTime.now().plusDays(EXPIRY_DAYS));
            if (saveOnce(e)) log.info("[Referral] refunded {} points to {} for cancelled {}",
                    -spent.getPoints(), spent.getPhone(), spent.getOrderId());
        }
    }

    // ── Partner app ─────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public AdminSummary adminSummary() {
        List<Customer> friends = new ArrayList<>(customerRepo.findByReferredByIsNotNull());
        friends.sort((a, b) -> b.getReferredAt() == null || a.getReferredAt() == null ? 0
                : b.getReferredAt().compareTo(a.getReferredAt()));
        Map<String, Customer> byPhone = new HashMap<>();
        List<PointsEntry> all = pointsRepo.findAll();
        List<AdminRow> rows = new ArrayList<>();
        long rewarded = 0;
        for (Customer f : friends) {
            Customer r = byPhone.computeIfAbsent(f.getReferredBy(), p -> customerRepo.findByPhone(p).orElse(null));
            boolean got = all.stream().anyMatch(e -> ("EARN:" + f.getPhone()).equals(e.getDedupeKey()));
            if (got) rewarded++;
            rows.add(new AdminRow(f.getPhone(), f.getName(), f.getReferredBy(),
                    r != null ? r.getName() : null, r != null ? r.getReferralCode() : null, f.getReferredAt(), got));
        }
        int earned = all.stream().filter(e -> e.getType() == PointsEntry.Type.EARN).mapToInt(PointsEntry::getPoints).sum();
        int spent = all.stream().filter(e -> e.getType() != PointsEntry.Type.EARN).mapToInt(e -> -e.getPoints()).sum();
        return new AdminSummary(friends.size(), rewarded, earned, spent, rows);
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    /**
     * Points still spendable: EARN/REFUND rows are lots that lapse at their
     * expiry; each REDEEM uses up the oldest lots that were still valid
     * when it happened.
     */
    static Balance balance(List<PointsEntry> entries, LocalDateTime now) {
        Deque<int[]> lots = new ArrayDeque<>();           // [points left, index]
        List<LocalDateTime> expiries = new ArrayList<>();
        for (PointsEntry e : entries) {
            if (e.getPoints() > 0) {
                expiries.add(e.getExpiresAt());
                lots.addLast(new int[]{e.getPoints(), expiries.size() - 1});
            } else {
                int toSpend = -e.getPoints();
                for (int[] lot : lots) {
                    if (toSpend == 0) break;
                    LocalDateTime exp = expiries.get(lot[1]);
                    if (exp != null && !exp.isAfter(e.getCreatedAt())) continue;
                    int take = Math.min(lot[0], toSpend);
                    lot[0] -= take;
                    toSpend -= take;
                }
            }
        }
        int available = 0, soon = 0;
        for (int[] lot : lots) {
            LocalDateTime exp = expiries.get(lot[1]);
            if (lot[0] <= 0 || (exp != null && !exp.isAfter(now))) continue;
            available += lot[0];
            if (exp != null && exp.isBefore(now.plusDays(7))) soon += lot[0];
        }
        return new Balance(available, soon);
    }

    private boolean canEnterCode(Customer c) {
        return c.getReferredBy() == null && hasNoOrders(c.getPhone());
    }

    private boolean hasNoOrders(String phone) {
        return orderRepo.findByMobileNumberOrderByOrderDateDesc(phone).stream()
                .noneMatch(o -> o.getOrderStatus() != OrderStatus.CANCELLED);
    }

    private Customer customer(String phone) {
        return customerRepo.findByPhone(phone).orElseGet(() -> {
            Customer c = new Customer();
            c.setPhone(phone);
            return customerRepo.save(c);
        });
    }

    private String ensureCode(Customer c) {
        if (c.getReferralCode() != null) return c.getReferralCode();
        String prefix = c.getName() == null ? "" : c.getName().replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
        prefix = prefix.length() > 5 ? prefix.substring(0, 5) : prefix;
        if (prefix.length() < 3) prefix = "SWAD";
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder code = new StringBuilder(prefix);
            for (int i = 0; i < 3; i++) code.append(CODE_CHARS.charAt(RANDOM.nextInt(CODE_CHARS.length())));
            if (customerRepo.findByReferralCodeIgnoreCase(code.toString()).isEmpty()) {
                c.setReferralCode(code.toString());
                customerRepo.save(c);
                return c.getReferralCode();
            }
        }
        throw new IllegalStateException("Could not make a unique invite code");
    }

    private static PointsEntry entry(String phone, PointsEntry.Type type, int points, String key) {
        PointsEntry e = new PointsEntry();
        e.setPhone(phone);
        e.setType(type);
        e.setPoints(points);
        e.setDedupeKey(key);
        e.setCreatedAt(LocalDateTime.now());
        return e;
    }

    private boolean saveOnce(PointsEntry e) {
        try {
            pointsRepo.save(e);
            return true;
        } catch (DataIntegrityViolationException dup) {
            return false;
        }
    }
}
