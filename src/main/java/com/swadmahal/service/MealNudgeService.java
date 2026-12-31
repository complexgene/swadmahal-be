package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Meal-time push nudges to customers: lunch, evening snacks, dinner and late
 * night, in playful Bangla-English. Each customer (and each not-logged-in app
 * install) gets at most ONE nudge a day — their slot for the day rotates
 * between the enabled slots — and nobody is nudged after ordering that day
 * or while the outlet is closed. Messages rotate too and can use {name}
 * (first name) and {fav} (their most-ordered dish). Every send is tracked
 * (see {@link NotificationTrackingService}) so the partner app shows opens
 * and orders per slot and per message.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MealNudgeService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** A slot still fires if the server was down at its exact minute, within this window. */
    private static final int LATE_WINDOW_MIN = 20;

    private final JdbcTemplate jdbc;
    private final OutletService outlet;
    private final MenuConfigRepository menuConfigRepo;
    private final OutletService outletService;
    private final FcmService fcmService;
    private final GuestPushService guestPushService;
    private final NotificationTrackingService tracking;

    public record Slot(String key, String label, String time, boolean enabled) {}
    public record Message(long id, String slot, String title, String body, boolean active) {}

    // ── Setup ───────────────────────────────────────────────────────────────

    @EventListener(ApplicationReadyEvent.class)
    @Order(10)
    public void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS meal_nudge_slots (
                  slot_key VARCHAR(16) PRIMARY KEY,
                  label VARCHAR(40) NOT NULL,
                  send_time VARCHAR(5) NOT NULL,
                  enabled BOOLEAN NOT NULL,
                  sort_order INT NOT NULL
                )""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS meal_nudge_messages (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  slot_key VARCHAR(16) NOT NULL,
                  title VARCHAR(120) NOT NULL,
                  body VARCHAR(300) NOT NULL,
                  active BOOLEAN NOT NULL,
                  INDEX idx_mnm_slot (slot_key)
                )""");
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM meal_nudge_slots", Integer.class);
        if (n != null && n > 0) return;
        Object[][] slots = {
                {"LUNCH", "Lunch", "12:30", 1}, {"SNACKS", "Evening snacks", "17:30", 2},
                {"DINNER", "Dinner", "20:00", 3}, {"LATE", "Late night", "22:00", 4}};
        for (Object[] s : slots) {
            jdbc.update("INSERT INTO meal_nudge_slots VALUES (?,?,?,?,?)", s[0], s[1], s[2], true, s[3]);
        }
        String[][] msgs = {
                {"LUNCH", "Lunch-er time hoye gelo 🍛", "{name}, pet e ki indur dourachhe? Garam bhaat-mangsho ready"},
                {"LUNCH", "Ranna-ghore jete ichhe korche na? 🙅", "Amra achhi! Thali order koro, garam garam pouchhe jabe"},
                {"LUNCH", "{fav} tomake miss korchhe 🥺", "Aaj lunch e abar hoye jak? Tap to order"},
                {"LUNCH", "Dupur 12:30 = biryani o'clock 🕧", "Ek plate biryani, tarpor ek ghum 😴 Perfect plan"},
                {"LUNCH", "Kaaj er majhe khide? 😋", "{name}, lunch break ta jomiye dao — order from Swadmahal"},
                {"SNACKS", "Cha er sathe ki? ☕", "Garam chop, roll, momo ready — snack time, {name}!"},
                {"SNACKS", "Bikel-er khide is real 😋", "Kichu crispy chai? Starters pouchhe jabe jhotpot"},
                {"SNACKS", "{fav} er kotha mone porchhe? 🤤", "Bikel e ekbar hoye jak — tap to order"},
                {"SNACKS", "Adda jombe, snacks chhara? 🍢", "Bondhuder jonno ekta platter order koro"},
                {"DINNER", "Aaj ranna off 🙅", "{name}, dinner amra pathachhi — biryani na kosha mangsho?"},
                {"DINNER", "Raat 8-ta, pet bolchhe 'khete dao' 🍗", "Dinner sorted with Swadmahal — just tap"},
                {"DINNER", "{fav} for dinner? 😍", "Tomar favourite ready — tap to order"},
                {"DINNER", "Netflix + biryani = 💯", "Series chalao, dinner amra anchhi 🍿"},
                {"DINNER", "Khide peyeche, {name}? 😋", "Garam garam dinner, 40 minute e tomar kachhe"},
                {"LATE", "Raat jaga khide? 🌙", "Kitchen ekhono khola — {name}, ekta late-night order?"},
                {"LATE", "Midnight craving shuru? 😋", "Roll ba biryani — quick order koro, kitchen bondho hobar aage"},
                {"LATE", "{fav} ekhono pawa jachhe 🌙", "Late-night treat — tap to order"},
        };
        for (String[] m : msgs) {
            jdbc.update("INSERT INTO meal_nudge_messages (slot_key, title, body, active) VALUES (?,?,?,?)",
                    m[0], m[1], m[2], true);
        }
        log.info("[MealNudge] seeded 4 slots and {} messages", msgs.length);
    }

    // ── Config (partner app) ───────────────────────────────────────────────

    public boolean enabled() {
        return Boolean.TRUE.equals(menuConfigRepo.findById(1).map(MenuConfig::getMealNudgesEnabled).orElse(null));
    }

    public void setEnabled(boolean on) {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseThrow();
        cfg.setMealNudgesEnabled(on);
        menuConfigRepo.save(cfg);
    }

    public List<Slot> slots() {
        return jdbc.query("SELECT slot_key, label, send_time, enabled FROM meal_nudge_slots ORDER BY sort_order",
                (rs, i) -> new Slot(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)));
    }

    public List<Message> messages() {
        return jdbc.query("SELECT id, slot_key, title, body, active FROM meal_nudge_messages ORDER BY slot_key, id",
                (rs, i) -> new Message(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5)));
    }

    public void updateSlot(String key, String time, Boolean enabled) {
        if (time != null) {
            if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new IllegalArgumentException("Time must be HH:mm");
            jdbc.update("UPDATE meal_nudge_slots SET send_time = ? WHERE slot_key = ?", time, key);
        }
        if (enabled != null) jdbc.update("UPDATE meal_nudge_slots SET enabled = ? WHERE slot_key = ?", enabled, key);
    }

    public long addMessage(String slot, String title, String body) {
        validate(title, body);
        if (slots().stream().noneMatch(s -> s.key().equals(slot))) throw new IllegalArgumentException("Unknown slot");
        jdbc.update("INSERT INTO meal_nudge_messages (slot_key, title, body, active) VALUES (?,?,?,?)",
                slot, title.strip(), body.strip(), true);
        return jdbc.queryForObject("SELECT MAX(id) FROM meal_nudge_messages", Long.class);
    }

    public void updateMessage(long id, String title, String body, Boolean active) {
        if (title != null || body != null) {
            Message m = messages().stream().filter(x -> x.id() == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown message"));
            String t = title != null ? title : m.title();
            String b = body != null ? body : m.body();
            validate(t, b);
            jdbc.update("UPDATE meal_nudge_messages SET title = ?, body = ? WHERE id = ?", t.strip(), b.strip(), id);
        }
        if (active != null) jdbc.update("UPDATE meal_nudge_messages SET active = ? WHERE id = ?", active, id);
    }

    public void deleteMessage(long id) {
        jdbc.update("DELETE FROM meal_nudge_messages WHERE id = ?", id);
    }

    private static void validate(String title, String body) {
        if (title == null || title.isBlank() || title.length() > 120) throw new IllegalArgumentException("Title: 1–120 characters");
        if (body == null || body.isBlank() || body.length() > 300) throw new IllegalArgumentException("Message: 1–300 characters");
    }

    /** Sends one message right now to one customer's phone (untracked test). */
    public boolean test(long messageId, String phone) {
        Message m = messages().stream().filter(x -> x.id() == messageId).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown message"));
        Map<String, String> fav = favourites(List.of(phone));
        Map<String, String> names = names(List.of(phone));
        long sendId = tracking.newSend("TEST", m.slot(), m.title(), m.body());
        return fcmService.pushToCustomer(phone, fill(m.title(), names.get(phone), fav.get(phone)),
                fill(m.body(), names.get(phone), fav.get(phone)), NotificationTrackingService.data(sendId));
    }

    // ── Scheduler ──────────────────────────────────────────────────────────

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Kolkata")
    public void tick() {
        if (!enabled()) return;
        // Never nudge customers while we're closed (closed for the day, or outside
        // opening hours): they can't order, and it reads as broken.
        if (!outlet.isOpenNow()) return;
        LocalTime now = LocalTime.now(IST).withSecond(0).withNano(0);
        for (Slot slot : slots()) {
            if (!slot.enabled()) continue;
            LocalTime at = LocalTime.parse(slot.time());
            if (now.isBefore(at) || now.isAfter(at.plusMinutes(LATE_WINDOW_MIN))) continue;
            Integer done = jdbc.queryForObject("SELECT COUNT(*) FROM push_sends WHERE kind = 'MEAL' AND slot = ? "
                    + "AND DATE(created_at) = CURDATE()", Integer.class, slot.key());
            if (done != null && done > 0) continue;
            try {
                run(slot);
            } catch (Exception e) {
                log.error("[MealNudge] {} failed: {}", slot.key(), e.getMessage(), e);
            }
        }
    }

    /** One slot's send. Public so it can be triggered manually from the partner app. */
    public Map<String, Object> run(Slot slot) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!outletService.isOpenNow()) {
            // Record the skip so it doesn't retry every minute of the window.
            tracking.newSend("MEAL", slot.key(), "(skipped — outlet closed)", null);
            log.info("[MealNudge] {} skipped: outlet closed", slot.key());
            out.put("skipped", "outlet closed");
            return out;
        }
        List<Message> pool = messages().stream().filter(m -> m.active() && m.slot().equals(slot.key())).toList();
        if (pool.isEmpty()) {
            tracking.newSend("MEAL", slot.key(), "(skipped — no messages)", null);
            out.put("skipped", "no active messages");
            return out;
        }
        List<String> enabledSlots = slots().stream().filter(Slot::enabled).map(Slot::key).toList();
        LocalDate today = LocalDate.now(IST);

        // Logged-in customers with a push token, minus anyone who ordered today.
        List<String> phones = jdbc.queryForList("SELECT DISTINCT mobile_number FROM customer_fcm_tokens", String.class);
        Set<String> orderedToday = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM orders WHERE DATE(order_date) = CURDATE()", String.class));
        List<String> targets = phones.stream()
                .filter(p -> p.matches("[6-9]\\d{9}") && !p.equals("9999999999") && !orderedToday.contains(p))
                .filter(p -> slotFor(p, today, enabledSlots).equals(slot.key()))
                .toList();
        Map<String, String> guests = new LinkedHashMap<>();
        guestPushService.guestTokensByVisitor().forEach((visitor, token) -> {
            if (slotFor("v:" + visitor, today, enabledSlots).equals(slot.key())) guests.put(visitor, token);
        });

        Map<String, String> names = names(targets);
        Map<String, String> favs = favourites(targets);
        long sendId = tracking.newSend("MEAL", slot.key(), slot.label(), null);
        Map<String, String> data = NotificationTrackingService.data(sendId);
        List<NotificationTrackingService.Recipient> recipients = new ArrayList<>();
        int sent = 0;
        for (String phone : targets) {
            Message m = pick(pool, phone, today, favs.get(phone) != null);
            String title = fill(m.title(), names.get(phone), favs.get(phone));
            String body = fill(m.body(), names.get(phone), favs.get(phone));
            if (fcmService.pushToCustomer(phone, title, body, data)) {
                sent++;
                recipients.add(new NotificationTrackingService.Recipient(phone, phone, m.id()));
            }
        }
        // Guests: no name, no favourite — group by message so each message is one multicast.
        Map<Message, List<String>> byMessage = new LinkedHashMap<>();
        Map<Message, List<String>> visitorsByMessage = new LinkedHashMap<>();
        guests.forEach((visitor, token) -> {
            Message m = pick(pool, "v:" + visitor, today, false);
            byMessage.computeIfAbsent(m, k -> new ArrayList<>()).add(token);
            visitorsByMessage.computeIfAbsent(m, k -> new ArrayList<>()).add(visitor);
        });
        int guestSent = 0;
        for (Map.Entry<Message, List<String>> e : byMessage.entrySet()) {
            Message m = e.getKey();
            int[] r = guestPushService.sendToTokens(e.getValue(), fill(m.title(), null, null),
                    fill(m.body(), null, null), data);
            guestSent += r[0];
            for (String v : visitorsByMessage.get(m)) {
                recipients.add(new NotificationTrackingService.Recipient("v:" + v, null, m.id()));
            }
        }
        tracking.addRecipients(sendId, recipients);
        log.info("[MealNudge] {} → {} customers, {} guests", slot.key(), sent, guestSent);
        out.put("sendId", sendId);
        out.put("customers", sent);
        out.put("guests", guestSent);
        return out;
    }

    /** Which enabled slot this person gets today — stable for the day, rotates day to day. */
    static String slotFor(String who, LocalDate day, List<String> enabledSlots) {
        if (enabledSlots.isEmpty()) return "";
        int h = Objects.hash(who, day.toEpochDay());
        return enabledSlots.get(Math.floorMod(h, enabledSlots.size()));
    }

    /** Rotates messages per person per day; {fav} messages only when we know their favourite. */
    static Message pick(List<Message> pool, String who, LocalDate day, boolean hasFav) {
        List<Message> usable = pool.stream()
                .filter(m -> hasFav || !(m.title() + m.body()).contains("{fav}")).toList();
        if (usable.isEmpty()) usable = pool;
        return usable.get(Math.floorMod(Objects.hash(who, day.toEpochDay(), "msg"), usable.size()));
    }

    static String fill(String text, String name, String fav) {
        String out = text.replace("{name}", name == null ? "" : name)
                .replace("{fav}", fav == null ? "Tomar favourite" : fav);
        // Tidy a blank {name}: "Khide peyeche, ? 😋" → "Khide peyeche? 😋", ", dinner" → "Dinner".
        out = out.replaceAll(",\\s*([?!.])", "$1").replaceAll("^\\s*,\\s*", "")
                .replaceAll("([—–-])\\s*,\\s*", "$1 ")
                .replaceAll("\\s{2,}", " ").replaceAll(" ([,!?.])", "$1").strip();
        return out.isEmpty() ? out : Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }

    public Map<String, String> names(Collection<String> phones) {
        Map<String, String> raw = new HashMap<>();
        jdbc.query("SELECT mobile_number, customer_name FROM orders WHERE customer_name IS NOT NULL ORDER BY order_date",
                rs -> { raw.put(rs.getString(1), rs.getString(2)); });
        jdbc.query("SELECT phone, name FROM customers WHERE name IS NOT NULL AND name <> ''",
                rs -> { raw.put(rs.getString(1), rs.getString(2)); });
        Map<String, String> out = new HashMap<>();
        for (String p : phones) {
            String n = raw.get(p);
            if (n == null) continue;
            String first = n.strip().split("\\s+")[0];
            if (first.length() >= 2 && !first.matches(".*\\d.*")) {
                out.put(p, first.substring(0, 1).toUpperCase() + first.substring(1).toLowerCase());
            }
        }
        return out;
    }

    /** Each customer's most-ordered dish (by quantity, non-cancelled orders). */
    private Map<String, String> favourites(Collection<String> phones) {
        if (phones.isEmpty()) return Map.of();
        Set<String> wanted = new HashSet<>(phones);
        Map<String, String> out = new HashMap<>();
        Map<String, Integer> best = new HashMap<>();
        jdbc.query("""
                SELECT o.mobile_number, oi.product_name, SUM(oi.quantity) q
                FROM order_items oi JOIN orders o ON o.order_id = oi.order_id
                WHERE o.order_status <> 'CANCELLED' AND oi.product_name IS NOT NULL
                GROUP BY o.mobile_number, oi.product_name""", rs -> {
            String phone = rs.getString(1);
            if (!wanted.contains(phone)) return;
            int q = rs.getInt(3);
            if (q > best.getOrDefault(phone, 0)) {
                best.put(phone, q);
                out.put(phone, shortDish(rs.getString(2)));
            }
        });
        return out;
    }

    /** "Basonti Pulao with Chicken Kasha [2 Pieces]" → "Basonti Pulao with Chicken Kasha". */
    static String shortDish(String name) {
        String s = name.replaceAll("\\s*[\\[(].*?[\\])]", "").strip();
        return s.length() > 40 ? s.substring(0, 40).strip() + "…" : s;
    }
}
