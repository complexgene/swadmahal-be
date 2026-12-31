package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.PromoCodeRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * Promobot: personal, one-time offers sent to the right customer at the
 * right moment, instead of public codes everyone can use.
 *
 * Rules (each with its own discount, minimum, validity and message):
 *   CART_LEFT    — added to cart / tapped checkout but didn't order: ~45 min later
 *   LAPSED       — ordered before, nothing in 14–60 days: daily at the rule's time
 *   SECOND_ORDER — ordered exactly once, 3–30 days ago: daily at the rule's time
 *
 * The offer itself is the AI's (PromoEngineService / promo brain): the same
 * personal code the customer sees on the outlet card today, sized so the
 * order still makes the minimum profit (ProfitFloor). Promobot only decides
 * WHO gets reminded and WHEN; rules no longer carry their own discount.
 * No AI offer for someone → no reminder.
 * Guards: off until switched on; at most one offer per customer every
 * cooldown days; nobody who already ordered today; stops issuing once this
 * week's Promobot discounts reach the weekly budget. Only logged-in
 * customers with notifications on (the code is personal, and they must hear
 * about it).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromobotService {

    static final java.time.ZoneId IST = FunnelService.IST;
    public static final String SOURCE = "PROMOBOT";
    private static final String CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final OutletService outlet;
    private final PromoCodeRepository promoRepo;
    private final FcmService fcm;
    private final NotificationTrackingService tracking;
    private final MealNudgeService nudges;
    private final OfferBudget budget;
    private final PromoEngineService engine;

    public record Rule(String key, String label, String description, boolean enabled, int discountPercent,
                       int capRupees, int minOrder, int validHours, String sendAt, String title, String body) {}

    public record Settings(boolean enabled, int weeklyBudget, int cooldownDays) {}

    @PostConstruct
    public void init() {
        String coll = " DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci";
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS promobot_settings (
                  id INT PRIMARY KEY,
                  enabled BOOLEAN NOT NULL DEFAULT FALSE,
                  weekly_budget INT NOT NULL DEFAULT 500,
                  cooldown_days INT NOT NULL DEFAULT 7
                )""" + coll);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS promobot_rules (
                  rule_key VARCHAR(20) PRIMARY KEY,
                  label VARCHAR(60) NOT NULL,
                  description VARCHAR(200),
                  enabled BOOLEAN NOT NULL DEFAULT TRUE,
                  discount_percent INT NOT NULL,
                  cap_rupees INT NOT NULL,
                  min_order INT NOT NULL,
                  valid_hours INT NOT NULL,
                  send_at VARCHAR(5),
                  title VARCHAR(120) NOT NULL,
                  body VARCHAR(250) NOT NULL,
                  sort_order INT NOT NULL DEFAULT 0
                )""" + coll);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS promobot_runs (
                  rule_key VARCHAR(20) NOT NULL,
                  day DATE NOT NULL,
                  PRIMARY KEY (rule_key, day)
                )""" + coll);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS promobot_sends (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  phone VARCHAR(15) NOT NULL,
                  rule_key VARCHAR(20) NOT NULL,
                  code VARCHAR(30) NOT NULL,
                  sent_at DATETIME NOT NULL,
                  KEY ix_phone (phone, sent_at)
                )""" + coll);
        jdbc.update("INSERT IGNORE INTO promobot_settings (id) VALUES (1)");
        // Offer budget as % of gross sales (weekly_budget is now the minimum).
        jdbc.execute("ALTER TABLE promobot_settings ADD COLUMN IF NOT EXISTS budget_pct DOUBLE NOT NULL DEFAULT "
                + OfferBudget.DEFAULT_PCT);
        jdbc.execute("ALTER TABLE promobot_settings ADD COLUMN IF NOT EXISTS offers_version INT NOT NULL DEFAULT 1");
        // v2 (once): bigger Promobot offers — cap ₹60 → ₹100 where it was still the old default.
        if (jdbc.update("UPDATE promobot_settings SET offers_version = 2 WHERE id = 1 AND offers_version < 2") > 0) {
            int n = jdbc.update("UPDATE promobot_rules SET cap_rupees = 100 WHERE discount_percent = 20 AND cap_rupees = 60");
            log.info("[Promobot] offers v2: {} rules raised to 20% up to ₹100", n);
        }
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM promobot_rules", Integer.class);
        if (n != null && n > 0) return;
        // Defaults follow the best past Zomato promo: 20% off up to ₹60, minimum ₹199.
        String sql = "INSERT INTO promobot_rules VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";
        jdbc.update(sql, "CART_LEFT", "Left food in the cart",
                "Added to cart or tapped checkout but didn't order — sent about 45 minutes later",
                true, 20, 100, 199, 3, null,
                "Your cart is waiting 🛒", "{name}, {offer} on it — auto-applied till {until}. Code {code}", 1);
        jdbc.update(sql, "LAPSED", "Haven't ordered in 14+ days",
                "Ordered before but nothing in the last 14–60 days — sent at dinner time",
                true, 20, 100, 199, 5, "18:00",
                "Missing Swadmahal? 😋", "{offer} on dinner today, {name} — auto-applied till {until}", 2);
        jdbc.update(sql, "SECOND_ORDER", "Ordered only once",
                "One order 3–30 days ago and none since — sent at dinner time",
                true, 20, 100, 199, 48, "18:00",
                "Round two? 🍛", "{offer} on your next order — auto-applied till {until}. Code {code}", 3);
        log.info("[Promobot] seeded 3 rules (off until switched on)");
    }

    // ── Settings & rules ────────────────────────────────────────────────────

    public Settings settings() {
        return jdbc.queryForObject("SELECT enabled, weekly_budget, cooldown_days FROM promobot_settings WHERE id = 1",
                (rs, i) -> new Settings(rs.getBoolean(1), rs.getInt(2), rs.getInt(3)));
    }

    public void updateSettings(Map<String, Object> body) {
        if (body.get("enabled") instanceof Boolean b) jdbc.update("UPDATE promobot_settings SET enabled = ? WHERE id = 1", b);
        if (body.get("weeklyBudget") instanceof Number n) {
            if (n.intValue() < 0 || n.intValue() > 100000) throw new IllegalArgumentException("Budget: ₹0–1,00,000");
            jdbc.update("UPDATE promobot_settings SET weekly_budget = ? WHERE id = 1", n.intValue());
        }
        if (body.get("budgetPct") instanceof Number n) {
            if (n.doubleValue() < 0 || n.doubleValue() > 50) throw new IllegalArgumentException("Budget: 0–50% of sales");
            jdbc.update("UPDATE promobot_settings SET budget_pct = ? WHERE id = 1", n.doubleValue());
        }
        if (body.get("cooldownDays") instanceof Number n) {
            if (n.intValue() < 1 || n.intValue() > 60) throw new IllegalArgumentException("Gap between offers: 1–60 days");
            jdbc.update("UPDATE promobot_settings SET cooldown_days = ? WHERE id = 1", n.intValue());
        }
    }

    public List<Rule> rules() {
        return jdbc.query("SELECT rule_key, label, description, enabled, discount_percent, cap_rupees, min_order, "
                        + "valid_hours, send_at, title, body FROM promobot_rules ORDER BY sort_order",
                (rs, i) -> new Rule(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getInt(5),
                        rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getString(10), rs.getString(11)));
    }

    public Rule rule(String key) {
        return rules().stream().filter(r -> r.key().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown rule"));
    }

    public void updateRule(String key, Map<String, Object> body) {
        rule(key);
        if (body.get("enabled") instanceof Boolean b) jdbc.update("UPDATE promobot_rules SET enabled = ? WHERE rule_key = ?", b, key);
        if (body.containsKey("sendAt") && !"CART_LEFT".equals(key)) {
            String t = String.valueOf(body.get("sendAt"));
            if (!t.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new IllegalArgumentException("Time as HH:MM, e.g. 18:00");
            jdbc.update("UPDATE promobot_rules SET send_at = ? WHERE rule_key = ?", t, key);
        }
        for (String[] f : new String[][]{{"title", "title", "120"}, {"body", "body", "250"}}) {
            if (body.get(f[0]) instanceof String t) {
                if (t.isBlank() || t.length() > Integer.parseInt(f[2])) {
                    throw new IllegalArgumentException(f[0] + ": 1–" + f[2] + " characters");
                }
                jdbc.update("UPDATE promobot_rules SET " + f[1] + " = ? WHERE rule_key = ?", t.strip(), key);
            }
        }
    }

    private void setInt(String key, Map<String, Object> body, String field, String column, int min, int max) {
        if (!(body.get(field) instanceof Number n)) return;
        if (n.intValue() < min || n.intValue() > max) throw new IllegalArgumentException(field + ": " + min + "–" + max);
        jdbc.update("UPDATE promobot_rules SET " + column + " = ? WHERE rule_key = ?", n.intValue(), key);
    }

    // ── Scheduler ───────────────────────────────────────────────────────────

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Kolkata")
    public void tick() {
        Settings s = settings();
        if (!s.enabled()) return;
        // Never nudge customers while we're closed (closed for the day, or outside
        // opening hours): they can't order, and it reads as broken.
        if (!outlet.isOpenNow()) return;
        LocalDateTime now = LocalDateTime.now(IST);
        for (Rule r : rules()) {
            if (!r.enabled()) continue;
            try {
                if ("CART_LEFT".equals(r.key())) {
                    if (now.getMinute() % 5 == 0) run(r, s);
                } else if (r.sendAt() != null) {
                    LocalTime at = LocalTime.parse(r.sendAt());
                    LocalTime t = now.toLocalTime();
                    if (t.isBefore(at) || t.isAfter(at.plusMinutes(20))) continue;
                    if (jdbc.update("INSERT IGNORE INTO promobot_runs VALUES (?, ?)", r.key(), now.toLocalDate()) == 0) continue;
                    run(r, s);
                }
            } catch (Exception e) {
                log.warn("[Promobot] {} failed: {}", r.key(), e.toString());
            }
        }
    }

    /** Issues and sends this rule's offers to everyone who qualifies right now. Returns how many. */
    public int run(Rule r, Settings s) {
        OfferBudget.Status b = budget.status();
        if (b.usedUp()) {
            log.info("[Promobot] {} skipped — offer budget used (₹{} of ₹{} in 7 days)", r.key(), b.spent(), b.budget());
            return 0;
        }
        List<String> targets = new ArrayList<>(candidates(r.key()));
        targets.removeAll(excluded(s.cooldownDays()));
        if (targets.isEmpty()) return 0;
        Map<String, String> names = nudges.names(targets);
        long sendId = tracking.newSend("PROMOBOT", r.key(), r.title(), r.body());
        List<NotificationTrackingService.Recipient> sent = new ArrayList<>();
        int offered = 0;
        for (String phone : targets) {
            PromoCode code = issue(phone, r);
            if (code == null) continue; // the AI has no offer for them today
            offered++;
            if (push(code, r, names.get(phone), sendId)) sent.add(new NotificationTrackingService.Recipient(phone, phone, null));
        }
        tracking.addRecipients(sendId, sent);
        log.info("[Promobot] {} → {} of {} had an AI offer ({} delivered)", r.key(), offered, targets.size(), sent.size());
        return offered;
    }

    /** Logged-in phones (with notifications on) that this rule fits right now. */
    List<String> candidates(String ruleKey) {
        LocalDateTime now = LocalDateTime.now(IST);
        Set<String> withPush = new HashSet<>(jdbc.queryForList(
                "SELECT mobile_number FROM customer_fcm_tokens", String.class));
        List<String> out = new ArrayList<>();
        if ("CART_LEFT".equals(ruleKey)) {
            // Last cart / checkout step today was 45–120 min ago, and no order since.
            jdbc.query("""
                    SELECT f.phone, MAX(f.created_at) FROM funnel_events f
                    WHERE f.day = ? AND f.stage IN ('ADD_TO_CART', 'CHECKOUT') AND f.phone IS NOT NULL
                    GROUP BY f.phone""", rs -> {
                LocalDateTime at = rs.getTimestamp(2).toLocalDateTime();
                if (at.isAfter(now.minusMinutes(120)) && at.isBefore(now.minusMinutes(45))) {
                    Integer since = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM orders WHERE mobile_number = ? AND order_date >= ?",
                            Integer.class, rs.getString(1), Timestamp.valueOf(at));
                    if (since != null && since == 0) out.add(rs.getString(1));
                }
            }, now.toLocalDate());
        } else {
            jdbc.query("""
                    SELECT mobile_number, COUNT(*), MAX(order_date) FROM orders
                    WHERE order_type = 'ONLINE' AND order_status <> 'CANCELLED' GROUP BY mobile_number""", rs -> {
                int count = rs.getInt(2);
                LocalDateTime last = rs.getTimestamp(3).toLocalDateTime();
                boolean fits = "LAPSED".equals(ruleKey)
                        ? last.isBefore(now.minusDays(14)) && last.isAfter(now.minusDays(60))
                        : count == 1 && last.isBefore(now.minusDays(3)) && last.isAfter(now.minusDays(30));
                if (fits) out.add(rs.getString(1));
            });
        }
        return out.stream()
                .filter(p -> p != null && p.matches("[6-9]\\d{9}") && !"9999999999".equals(p))
                .filter(withPush::contains)
                .distinct()
                .toList();
    }

    /** Phones that mustn't get an offer now: ordered today, or had one within the cooldown. */
    private Set<String> excluded(int cooldownDays) {
        Set<String> out = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM orders WHERE DATE(order_date) = CURDATE()", String.class));
        Timestamp since = Timestamp.valueOf(LocalDateTime.now(IST).minusDays(cooldownDays));
        out.addAll(jdbc.queryForList("SELECT DISTINCT phone FROM promobot_sends WHERE sent_at >= ?", String.class, since));
        out.addAll(jdbc.queryForList("SELECT DISTINCT phone FROM promo_codes WHERE source = ? AND created_at >= ? " + NOT_ENGINE,
                String.class, SOURCE, since)); // reminders sent before they carried AI offers
        return out;
    }

    /** The AI's offer for this customer today, logged as sent by this rule; null if there's none. */
    PromoCode issue(String phone, Rule r) {
        PromoCode p = engine.reminderOffer(phone);
        if (p == null) return null;
        jdbc.update("INSERT INTO promobot_sends (phone, rule_key, code, sent_at) VALUES (?,?,?,?)",
                phone, r.key(), p.getCode(), Timestamp.valueOf(LocalDateTime.now(IST)));
        return p;
    }

    private boolean push(PromoCode code, Rule r, String name, long sendId) {
        String outlet = engine.outletName(code.getOutletId());
        return fcm.pushToCustomer(code.getPhone(), fill(r.title(), code, name, outlet), fill(r.body(), code, name, outlet),
                NotificationTrackingService.data(sendId));
    }

    /** {offer} {until} {code} {min} {outlet}, then {name} as in meal nudges. */
    static String fill(String text, PromoCode c, String name, String outlet) {
        // "Missing Swadmahal?" reads right for whichever outlet the offer is at.
        if (outlet != null && !text.contains("{outlet}")) text = text.replace("Swadmahal", outlet);
        String t = text.replace("{offer}", PromoEligibility.describe(c)
                        + (c.getOutletId() != null && outlet != null ? " at " + outlet : ""))
                .replace("{outlet}", outlet == null ? "Swadmahal" : outlet)
                .replace("{until}", until(c.getExpiresAt(), LocalDateTime.now(IST)))
                .replace("{code}", c.getCode())
                .replace("{min}", "₹" + c.getMinOrderValue());
        return MealNudgeService.fill(t, name, null);
    }

    /** "9 PM", "9:30 PM", or "Thu 6 PM" when it's not today. */
    static String until(LocalDateTime at, LocalDateTime now) {
        String time = at.format(DateTimeFormatter.ofPattern(at.getMinute() == 0 ? "h a" : "h:mm a", Locale.ENGLISH));
        if (at.toLocalDate().equals(now.toLocalDate())) return time;
        if (at.toLocalDate().equals(now.toLocalDate().plusDays(1))) return "tomorrow " + time;
        return at.format(DateTimeFormatter.ofPattern("EEE ", Locale.ENGLISH)) + time;
    }

    /** Sends this rule's offer to one phone now, skipping every check — to see it on your own phone. */
    public String test(String key, String phone) {
        Rule r = rule(key);
        if (phone == null || !phone.matches("[6-9]\\d{9}")) throw new IllegalArgumentException("Enter a 10-digit mobile number");
        PromoCode code = issue(phone, r);
        if (code == null) {
            throw new IllegalArgumentException("The AI has no offer for that number today — AI offers are off, the offer "
                    + "budget is used up, or no outlet's orders can carry a discount and still make the minimum profit");
        }
        long sendId = tracking.newSend("TEST", key, r.title(), r.body());
        boolean ok = push(code, r, nudges.names(List.of(phone)).get(phone), sendId);
        if (!ok) throw new IllegalArgumentException("No app with notifications on for that number — code " + code.getCode() + " still works");
        return code.getCode();
    }

    // ── Results ─────────────────────────────────────────────────────────────

    /** Promobot discounts on this week's (Mon–Sun, IST) non-cancelled orders, ₹. */
    public int spentThisWeek() {
        LocalDate monday = LocalDate.now(IST).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Double v = jdbc.queryForObject("""
                SELECT COALESCE(SUM(o.promo_discount), 0) FROM orders o JOIN promo_codes p ON p.code = o.promo_code
                WHERE p.source = ? AND o.order_status <> 'CANCELLED' AND o.order_date >= ?""",
                Double.class, SOURCE, Timestamp.valueOf(monday.atStartOfDay()));
        return v == null ? 0 : (int) Math.round(v);
    }

    /** Per rule, last [days] days: offers sent, used, discount given, food sales they brought. */
    /** AI-offer (ENGINE:…) and welcome (W:…) codes share Promobot's source but aren't Promobot rules. */
    static final String NOT_ENGINE = "AND (rule_key IS NULL OR (rule_key NOT LIKE 'ENGINE:%' AND rule_key NOT LIKE 'W:%'))";

    public Map<String, Map<String, Number>> stats(int days) {
        Map<String, Map<String, Number>> out = new LinkedHashMap<>();
        Timestamp from = Timestamp.valueOf(LocalDateTime.now(IST).minusDays(days));
        for (Rule r : rules()) out.put(r.key(), new LinkedHashMap<>(Map.of("sent", 0, "used", 0, "discount", 0, "sales", 0)));
        jdbc.query("SELECT rule_key, COUNT(*) FROM promobot_sends WHERE sent_at >= ? GROUP BY rule_key",
                rs -> { out.computeIfAbsent(rs.getString(1), k -> new LinkedHashMap<>()).put("sent", rs.getInt(2)); }, from);
        jdbc.query("""
                SELECT s.rule_key, COUNT(*), COALESCE(SUM(o.promo_discount), 0), COALESCE(SUM(o.order_amount), 0)
                FROM promobot_sends s JOIN orders o ON o.promo_code = s.code
                WHERE s.sent_at >= ? AND o.order_status <> 'CANCELLED' AND o.order_date >= s.sent_at
                GROUP BY s.rule_key""", rs -> {
            Map<String, Number> m = out.computeIfAbsent(rs.getString(1), k -> new LinkedHashMap<>());
            m.put("used", rs.getInt(2));
            m.put("discount", Math.round(rs.getDouble(3)));
            m.put("sales", Math.round(rs.getDouble(4)));
        }, from);
        return out;
    }

    /** Latest offers, newest first: code, who, rule, when, expiry, and the order that used it. */
    public List<Map<String, Object>> recent(int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.code, s.phone, s.rule_key, s.sent_at created_at, p.expires_at,
                       (SELECT o.order_id FROM orders o WHERE o.promo_code = s.code AND o.order_status <> 'CANCELLED' LIMIT 1) order_id
                FROM promobot_sends s LEFT JOIN promo_codes p ON p.code = s.code
                ORDER BY s.sent_at DESC LIMIT ?""", limit);
        Map<String, String> names = nudges.names(rows.stream().map(r -> (String) r.get("phone")).toList());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.get("code"));
            m.put("phone", r.get("phone"));
            m.put("name", names.get((String) r.get("phone")));
            m.put("rule", r.get("rule_key"));
            m.put("sentAt", String.valueOf(r.get("created_at")));
            m.put("expiresAt", String.valueOf(r.get("expires_at")));
            m.put("orderId", r.get("order_id"));
            out.add(m);
        }
        return out;
    }
}
