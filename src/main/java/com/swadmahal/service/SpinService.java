package com.swadmahal.service;

import com.swadmahal.model.PromoCode;
import com.swadmahal.repository.PromoCodeRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Spin & Win: a prize wheel in the customer app. The prize is drawn HERE,
 * before the wheel turns — the app only animates to it — so nobody can game
 * it, and every prize is a personal one-use coupon that still goes through
 * the profit floor and the weekly offer budget at checkout.
 *
 * <p>Spins a customer gets (each switchable in the partner app):
 * <ul>
 *   <li>WELCOME — one, the first time they log in;</li>
 *   <li>ORDER   — one after each delivered app order (since Spin & Win started);</li>
 *   <li>DAILY   — one a day (for launch weeks).</li>
 * </ul>
 * Prizes and their chances live in spin_prizes; a weight of 0 or active=false
 * takes a prize off the wheel.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SpinService {

    public static final String SOURCE = "SPIN";
    private static final Set<String> KINDS = Set.of("FLAT", "PERCENT", "FREE_DELIVERY");
    private static final String[] COLORS = {"#E65C00", "#1F8A3B", "#7B2FF7", "#C2185B", "#00796B", "#283593", "#F9A825", "#5D4037"};

    private final JdbcTemplate jdbc;
    private final PromoCodeRepository promoRepo;
    private final OfferBudget budget;
    private final SecureRandom random = new SecureRandom();

    public record Prize(long id, String label, String kind, int value, int cap, int minOrder, int weight,
                        boolean active, int sortOrder, String color) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("label", label); m.put("kind", kind); m.put("value", value);
            m.put("cap", cap); m.put("minOrder", minOrder); m.put("weight", weight);
            m.put("active", active); m.put("sortOrder", sortOrder); m.put("color", color);
            return m;
        }
    }

    public record Settings(boolean enabled, boolean welcomeSpin, boolean orderSpin, boolean dailySpin,
                           int validHours, LocalDateTime startedAt) {}

    @PostConstruct
    void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS spin_config (
                  id INT PRIMARY KEY,
                  enabled BOOLEAN NOT NULL DEFAULT TRUE,
                  welcome_spin BOOLEAN NOT NULL DEFAULT TRUE,
                  order_spin BOOLEAN NOT NULL DEFAULT TRUE,
                  daily_spin BOOLEAN NOT NULL DEFAULT FALSE,
                  valid_hours INT NOT NULL DEFAULT 48,
                  started_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS spin_prizes (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  label VARCHAR(24) NOT NULL,
                  kind VARCHAR(16) NOT NULL,
                  value INT NOT NULL DEFAULT 0,
                  cap INT NOT NULL DEFAULT 0,
                  min_order INT NOT NULL DEFAULT 0,
                  weight INT NOT NULL DEFAULT 10,
                  active BOOLEAN NOT NULL DEFAULT TRUE,
                  sort_order INT NOT NULL DEFAULT 0
                ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS spins (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  phone VARCHAR(15) NOT NULL,
                  reason VARCHAR(10) NOT NULL,
                  prize_id BIGINT,
                  prize_label VARCHAR(24),
                  code VARCHAR(30),
                  created_at DATETIME NOT NULL,
                  INDEX idx_spins_phone (phone)
                ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        Integer cfg = jdbc.queryForObject("SELECT COUNT(*) FROM spin_config", Integer.class);
        if (cfg == null || cfg == 0) {
            jdbc.update("INSERT INTO spin_config (id, started_at) VALUES (1, ?)", Timestamp.valueOf(now()));
        }
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM spin_prizes", Integer.class);
        if (n == null || n == 0) {
            // Default wheel: everyone wins something; the big one is rare.
            Object[][] rows = {
                    {"₹40 OFF", "FLAT", 40, 0, 199, 30},
                    {"FREE DELIVERY", "FREE_DELIVERY", 0, 0, 149, 20},
                    {"₹60 OFF", "FLAT", 60, 0, 249, 25},
                    {"20% OFF", "PERCENT", 20, 100, 299, 8},
                    {"₹80 OFF", "FLAT", 80, 0, 299, 15},
                    {"₹125 OFF", "FLAT", 125, 0, 399, 2},
            };
            int i = 0;
            for (Object[] r : rows) {
                jdbc.update("INSERT INTO spin_prizes (label, kind, value, cap, min_order, weight, sort_order) VALUES (?,?,?,?,?,?,?)",
                        r[0], r[1], r[2], r[3], r[4], r[5], i++);
            }
            log.info("[Spin] seeded the default wheel");
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(FunnelService.IST);
    }

    // ── Config ─────────────────────────────────────────────────────────────

    public Settings settings() {
        return jdbc.queryForObject("SELECT enabled, welcome_spin, order_spin, daily_spin, valid_hours, started_at FROM spin_config WHERE id = 1",
                (rs, i) -> new Settings(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4),
                        rs.getInt(5), rs.getTimestamp(6).toLocalDateTime()));
    }

    public void updateSettings(Map<String, Object> b) {
        for (String[] f : new String[][]{{"enabled", "enabled"}, {"welcomeSpin", "welcome_spin"},
                {"orderSpin", "order_spin"}, {"dailySpin", "daily_spin"}}) {
            if (b.get(f[0]) instanceof Boolean v) jdbc.update("UPDATE spin_config SET " + f[1] + " = ? WHERE id = 1", v);
        }
        if (b.get("validHours") instanceof Number h) {
            int v = h.intValue();
            if (v < 1 || v > 24 * 30) throw new IllegalArgumentException("Valid for 1 hour to 30 days");
            jdbc.update("UPDATE spin_config SET valid_hours = ? WHERE id = 1", v);
        }
    }

    public List<Prize> prizes() {
        List<Prize> list = jdbc.query("SELECT id, label, kind, value, cap, min_order, weight, active, sort_order FROM spin_prizes ORDER BY sort_order, id",
                (rs, i) -> new Prize(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5),
                        rs.getInt(6), rs.getInt(7), rs.getBoolean(8), rs.getInt(9), null));
        List<Prize> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Prize p = list.get(i);
            out.add(new Prize(p.id(), p.label(), p.kind(), p.value(), p.cap(), p.minOrder(), p.weight(), p.active(),
                    p.sortOrder(), COLORS[i % COLORS.length]));
        }
        return out;
    }

    /** What's on the wheel: active prizes with a chance above 0. */
    public List<Prize> wheel() {
        List<Prize> w = new ArrayList<>();
        int i = 0;
        for (Prize p : prizes()) {
            if (!p.active() || p.weight() <= 0) continue;
            w.add(new Prize(p.id(), p.label(), p.kind(), p.value(), p.cap(), p.minOrder(), p.weight(), true,
                    p.sortOrder(), COLORS[i++ % COLORS.length]));
        }
        return w;
    }

    public Prize savePrize(Long id, Map<String, Object> b) {
        String label = b.get("label") == null ? null : b.get("label").toString().strip();
        String kind = b.get("kind") == null ? null : b.get("kind").toString().trim().toUpperCase();
        if (id == null) {
            if (label == null || label.isEmpty() || label.length() > 24) throw new IllegalArgumentException("Label: 1–24 characters");
            if (kind == null || !KINDS.contains(kind)) throw new IllegalArgumentException("Type: FLAT, PERCENT or FREE_DELIVERY");
            Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(sort_order), 0) FROM spin_prizes", Integer.class);
            jdbc.update("INSERT INTO spin_prizes (label, kind, sort_order) VALUES (?,?,?)", label, kind, (max == null ? 0 : max) + 1);
            id = jdbc.queryForObject("SELECT MAX(id) FROM spin_prizes", Long.class);
        } else {
            if (label != null) {
                if (label.isEmpty() || label.length() > 24) throw new IllegalArgumentException("Label: 1–24 characters");
                jdbc.update("UPDATE spin_prizes SET label = ? WHERE id = ?", label, id);
            }
            if (kind != null) {
                if (!KINDS.contains(kind)) throw new IllegalArgumentException("Type: FLAT, PERCENT or FREE_DELIVERY");
                jdbc.update("UPDATE spin_prizes SET kind = ? WHERE id = ?", kind, id);
            }
        }
        for (String[] f : new String[][]{{"value", "value"}, {"cap", "cap"}, {"minOrder", "min_order"},
                {"weight", "weight"}, {"sortOrder", "sort_order"}}) {
            if (b.get(f[0]) instanceof Number v) {
                if (v.intValue() < 0) throw new IllegalArgumentException(f[0] + " can't be negative");
                jdbc.update("UPDATE spin_prizes SET " + f[1] + " = ? WHERE id = ?", v.intValue(), id);
            }
        }
        if (b.get("active") instanceof Boolean a) jdbc.update("UPDATE spin_prizes SET active = ? WHERE id = ?", a, id);
        final long pid = id;
        Prize p = prizes().stream().filter(x -> x.id() == pid).findFirst().orElseThrow();
        if ("FLAT".equals(p.kind()) && p.value() > 0 && p.minOrder() <= p.value()) {
            throw new IllegalArgumentException("Minimum order must be more than the ₹ off");
        }
        if ("PERCENT".equals(p.kind()) && (p.value() <= 0 || p.value() > 90)) {
            throw new IllegalArgumentException("Percent: 1–90");
        }
        return p;
    }

    public void deletePrize(long id) {
        jdbc.update("DELETE FROM spin_prizes WHERE id = ?", id);
    }

    // ── Spins ──────────────────────────────────────────────────────────────

    /** The reason for the spin this customer may take now, or null. */
    public String nextSpin(String phone) {
        Settings s = settings();
        if (!s.enabled() || phone == null || phone.isBlank() || wheel().isEmpty()) return null;
        if (budget.status().usedUp()) return null;
        if (s.welcomeSpin() && count(phone, "WELCOME") == 0) return "WELCOME";
        if (s.orderSpin()) {
            Integer delivered = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM orders WHERE mobile_number = ? AND order_status = 'DELIVERED'
                      AND COALESCE(order_type, 'ONLINE') = 'ONLINE' AND order_date >= ?""",
                    Integer.class, phone, Timestamp.valueOf(s.startedAt()));
            if (delivered != null && delivered > count(phone, "ORDER")) return "ORDER";
        }
        if (s.dailySpin()) {
            Integer today = jdbc.queryForObject("SELECT COUNT(*) FROM spins WHERE phone = ? AND reason = 'DAILY' AND created_at >= ?",
                    Integer.class, phone, Timestamp.valueOf(LocalDate.now(FunnelService.IST).atStartOfDay()));
            if (today == null || today == 0) return "DAILY";
        }
        return null;
    }

    private int count(String phone, String reason) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM spins WHERE phone = ? AND reason = ?", Integer.class, phone, reason);
        return n == null ? 0 : n;
    }

    /** Pick by weight. Package-private for tests. */
    static Prize pick(List<Prize> wheel, int roll) {
        int total = wheel.stream().mapToInt(Prize::weight).sum();
        int r = Math.floorMod(roll, Math.max(1, total));
        for (Prize p : wheel) {
            r -= p.weight();
            if (r < 0) return p;
        }
        return wheel.get(wheel.size() - 1);
    }

    /** Takes the customer's spin: draws the prize and issues their coupon. */
    @Transactional
    public synchronized Map<String, Object> spin(String phone) {
        String reason = nextSpin(phone);
        if (reason == null) throw new IllegalStateException("No spin available right now");
        List<Prize> wheel = wheel();
        Prize p = pick(wheel, random.nextInt(Integer.MAX_VALUE));
        int index = wheel.indexOf(p);
        LocalDateTime now = now();
        LocalDateTime expires = now.plusHours(settings().validHours());

        PromoCode c = new PromoCode();
        c.setCode(newCode());
        c.setPhone(phone);
        c.setSource(SOURCE);
        c.setRuleKey("SPIN:" + reason);
        c.setMaxUses(1);
        c.setExpiresAt(expires);
        c.setMinOrderValue(p.minOrder());
        c.setFirstOrderOnly(false);
        c.setActive(true);
        switch (p.kind()) {
            case "FREE_DELIVERY" -> { c.setFreeDelivery(true); c.setDiscountPercent(0); c.setCapRupees(p.cap()); }
            case "PERCENT" -> { c.setFreeDelivery(false); c.setDiscountPercent(p.value()); c.setCapRupees(p.cap() > 0 ? p.cap() : 9999); }
            default -> { c.setFreeDelivery(false); c.setDiscountPercent(100); c.setCapRupees(p.value()); }
        }
        promoRepo.save(c);
        jdbc.update("INSERT INTO spins (phone, reason, prize_id, prize_label, code, created_at) VALUES (?,?,?,?,?,?)",
                phone, reason, p.id(), p.label(), c.getCode(), Timestamp.valueOf(now));
        log.info("[Spin] {} ({}) won {} → {}", phone, reason, p.label(), c.getCode());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("index", index);
        m.put("prize", p.toMap());
        m.put("code", c.getCode());
        m.put("headline", PromoEligibility.headline(c));
        m.put("minOrder", p.minOrder());
        m.put("expiresAt", expires.toString());
        m.put("reason", reason);
        m.put("moreSpins", nextSpin(phone) != null);
        return m;
    }

    private String newCode() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        for (int t = 0; t < 20; t++) {
            StringBuilder sb = new StringBuilder("SPIN");
            for (int i = 0; i < 5; i++) sb.append(chars.charAt(random.nextInt(chars.length())));
            if (promoRepo.findByCodeIgnoreCaseAndActiveTrue(sb.toString()).isEmpty()) return sb.toString();
        }
        return "SPIN" + System.currentTimeMillis() % 100000000;
    }

    /** Spins, coupons used, and what those orders brought in, over the last [days]. */
    public Map<String, Object> report(int days) {
        LocalDateTime since = now().minusDays(days);
        Map<String, Object> m = new LinkedHashMap<>();
        Integer spins = jdbc.queryForObject("SELECT COUNT(*) FROM spins WHERE created_at >= ?", Integer.class, Timestamp.valueOf(since));
        Integer people = jdbc.queryForObject("SELECT COUNT(DISTINCT phone) FROM spins WHERE created_at >= ?", Integer.class, Timestamp.valueOf(since));
        Map<String, Object> used = jdbc.queryForMap("""
                SELECT COUNT(*) orders, COALESCE(SUM(o.order_amount), 0) sales, COALESCE(SUM(o.promo_discount), 0) discount
                  FROM orders o JOIN spins s ON s.code = o.promo_code
                 WHERE s.created_at >= ? AND o.order_status <> 'CANCELLED'""", Timestamp.valueOf(since));
        m.put("days", days);
        m.put("spins", spins == null ? 0 : spins);
        m.put("customers", people == null ? 0 : people);
        m.put("ordersFromPrizes", used.get("orders"));
        m.put("sales", used.get("sales"));
        m.put("discount", used.get("discount"));
        List<Map<String, Object>> byPrize = jdbc.queryForList("""
                SELECT s.prize_label label, COUNT(*) won, SUM(CASE WHEN o.id IS NULL THEN 0 ELSE 1 END) used
                  FROM spins s LEFT JOIN orders o ON o.promo_code = s.code AND o.order_status <> 'CANCELLED'
                 WHERE s.created_at >= ? GROUP BY s.prize_label ORDER BY won DESC""", Timestamp.valueOf(since));
        m.put("byPrize", byPrize);
        return m;
    }
}
