package com.swadmahal.service;

import com.swadmahal.model.FunnelEvent;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.repository.FunnelEventRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The customer ordering funnel for the partner app, Zomato-style: people who
 * opened the app → browsed the menu → added to cart → tapped checkout →
 * orders placed → delivered. The first four are unique app installs per day,
 * reported by the customer app; the last two are online orders from the
 * orders table. Each day is compared with the same weekday a week earlier.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FunnelService {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final FunnelEventRepository funnelRepo;
    private final OrderRepository orderRepo;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    /**
     * [platforms] / [previousPlatforms]: how many of [count] / [previous] came
     * from each platform — "android", "ios", or "unknown".
     */
    public record Step(String key, String label, long count, long previous,
                       Map<String, Long> platforms, Map<String, Long> previousPlatforms) {}

    /**
     * [visitors30d]: unique app installs per platform over the 30 days ending
     * on [date] — the overall platform split, steadier than a single day.
     */
    public record Funnel(LocalDate date, LocalDate comparedWith, List<Step> steps, Map<String, Long> visitors30d) {}

    /**
     * Records a stage for a visitor today; repeats on the same day are ignored.
     * [phone] (from the customer's login, may be null) is also attached to the
     * install's earlier anonymous events.
     */
    @Transactional
    public void record(String visitorId, FunnelEvent.Stage stage, String platform, String phone) {
        LocalDate today = LocalDate.now(IST);
        if (phone != null) funnelRepo.linkPhone(visitorId, phone);
        if (funnelRepo.existsByDayAndStageAndVisitorId(today, stage, visitorId)) return;
        FunnelEvent e = new FunnelEvent();
        e.setDay(today);
        e.setStage(stage);
        e.setVisitorId(visitorId);
        e.setPhone(phone);
        e.setPlatform(platform);
        e.setCreatedAt(LocalDateTime.now(IST));
        try {
            funnelRepo.save(e);
        } catch (DataIntegrityViolationException dup) {
            // Same event arrived twice at once — the unique key already has it.
        }
    }

    public record DropOff(String phone, String name, String furthest, String platform) {}

    /** One identified customer over a date range: furthest step, whether they ordered online, last day seen. */
    public record Person(String phone, String name, String furthest, boolean ordered, LocalDate lastSeen) {}

    /** Identified people, and anonymous (not logged in) installs counted per furthest step. */
    public record People(LocalDate from, LocalDate to, List<Person> people, Map<String, Integer> anonymousByStep) {}

    /**
     * Everyone who used the app between [from] and [to] (inclusive, IST days):
     * logged-in customers by phone with the furthest step they reached and
     * whether they placed an online order in that range; the rest counted.
     */
    @Transactional(readOnly = true)
    public People people(LocalDate from, LocalDate to) {
        Map<String, FunnelEvent.Stage> furthest = new java.util.HashMap<>();
        Map<String, String> phoneOf = new java.util.HashMap<>();
        Map<String, LocalDate> lastSeen = new java.util.HashMap<>();
        for (FunnelEvent e : funnelRepo.findByDayBetween(from, to)) {
            furthest.merge(e.getVisitorId(), e.getStage(), (a, b) -> a.ordinal() >= b.ordinal() ? a : b);
            if (e.getPhone() != null) phoneOf.put(e.getVisitorId(), e.getPhone());
            lastSeen.merge(e.getVisitorId(), e.getDay(), (a, b) -> a.isAfter(b) ? a : b);
        }
        java.util.Set<String> ordered = new java.util.HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM orders WHERE order_type = 'ONLINE' AND order_status <> 'CANCELLED'"
                        + " AND DATE(order_date) BETWEEN ? AND ?", String.class, from, to));
        Map<String, String> names = customerNames();

        Map<String, Person> people = new java.util.LinkedHashMap<>();
        Map<String, Integer> anonymous = new java.util.LinkedHashMap<>();
        for (FunnelEvent.Stage s : FunnelEvent.Stage.values()) anonymous.put(s.name(), 0);
        for (var entry : furthest.entrySet()) {
            String phone = phoneOf.get(entry.getKey());
            if (phone == null) {
                anonymous.merge(entry.getValue().name(), 1, Integer::sum);
                continue;
            }
            if ("9999999999".equals(phone)) continue;          // App Store reviewer test account
            Person prev = people.get(phone);
            FunnelEvent.Stage stage = entry.getValue();
            LocalDate seen = lastSeen.get(entry.getKey());
            if (prev != null) {
                if (FunnelEvent.Stage.valueOf(prev.furthest()).ordinal() > stage.ordinal()) stage = FunnelEvent.Stage.valueOf(prev.furthest());
                if (prev.lastSeen().isAfter(seen)) seen = prev.lastSeen();
            }
            people.put(phone, new Person(phone, names.get(phone), stage.name(), ordered.contains(phone), seen));
        }
        List<Person> list = new ArrayList<>(people.values());
        list.sort((a, b) -> b.lastSeen().compareTo(a.lastSeen()));
        return new People(from, to, list, anonymous);
    }

    private Map<String, String> customerNames() {
        Map<String, String> names = new java.util.HashMap<>();
        jdbc.query("SELECT mobile_number, MAX(customer_name) FROM orders GROUP BY mobile_number",
                rs -> { names.put(rs.getString(1), rs.getString(2)); });
        jdbc.query("SELECT phone, name FROM customers", rs -> {
            if (rs.getString(2) != null && !rs.getString(2).isBlank()) names.put(rs.getString(1), rs.getString(2));
        });
        return names;
    }

    public record DropOffs(LocalDate date, List<DropOff> people, int anonymous) {}

    /**
     * People who used the app on [date] but placed no online order that day,
     * with the furthest step they reached — logged-in ones by phone, the
     * rest only counted.
     */
    @Transactional(readOnly = true)
    public DropOffs dropOffs(LocalDate date) {
        Map<String, FunnelEvent.Stage> furthest = new java.util.HashMap<>();
        Map<String, String> phoneOf = new java.util.HashMap<>();
        Map<String, String> platformOf = new java.util.HashMap<>();
        for (FunnelEvent e : funnelRepo.findByDay(date)) {
            furthest.merge(e.getVisitorId(), e.getStage(), (a, b) -> a.ordinal() >= b.ordinal() ? a : b);
            if (e.getPhone() != null) phoneOf.put(e.getVisitorId(), e.getPhone());
            if (e.getPlatform() != null) platformOf.put(e.getVisitorId(), e.getPlatform());
        }
        // order_date holds Indian wall-clock time in the database.
        java.util.Set<String> ordered = new java.util.HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM orders WHERE order_type = 'ONLINE' AND DATE(order_date) = ?",
                String.class, date));
        Map<String, String> names = new java.util.HashMap<>();
        jdbc.query("SELECT mobile_number, MAX(customer_name) FROM orders GROUP BY mobile_number",
                rs -> { names.put(rs.getString(1), rs.getString(2)); });
        jdbc.query("SELECT phone, name FROM customers", rs -> {
            if (rs.getString(2) != null && !rs.getString(2).isBlank()) names.put(rs.getString(1), rs.getString(2));
        });

        Map<String, DropOff> people = new java.util.LinkedHashMap<>();
        int anonymous = 0;
        for (var entry : furthest.entrySet()) {
            String phone = phoneOf.get(entry.getKey());
            if (phone == null) { anonymous++; continue; }
            if (ordered.contains(phone) || "9999999999".equals(phone)) continue;
            DropOff prev = people.get(phone);
            if (prev == null || FunnelEvent.Stage.valueOf(prev.furthest()).ordinal() < entry.getValue().ordinal()) {
                people.put(phone, new DropOff(phone, names.get(phone), entry.getValue().name(),
                        platformOf.get(entry.getKey())));
            }
        }
        List<DropOff> list = new ArrayList<>(people.values());
        list.sort((a, b) -> FunnelEvent.Stage.valueOf(b.furthest()).ordinal()
                - FunnelEvent.Stage.valueOf(a.furthest()).ordinal());
        return new DropOffs(date, list, anonymous);
    }

    @Transactional(readOnly = true)
    public Funnel funnel(LocalDate date) {
        LocalDate compare = date.minusDays(7);
        Map<String, Long> now = counts(date);
        Map<String, Long> before = counts(compare);
        Map<String, Map<String, Long>> platforms = platformCounts(date);
        Map<String, Map<String, Long>> previousPlatforms = platformCounts(compare);
        List<Step> steps = new ArrayList<>();
        String[][] labels = {
                {"APP_OPEN", "App opens"},
                {"MENU_BROWSE", "Menu browsed"},
                {"ADD_TO_CART", "Cart builds"},
                {"CHECKOUT", "Checkout taps"},
                {"ORDER_PLACED", "Orders placed"},
                {"DELIVERED", "Delivered orders"},
        };
        for (String[] l : labels) {
            steps.add(new Step(l[0], l[1], now.getOrDefault(l[0], 0L), before.getOrDefault(l[0], 0L),
                    platforms.getOrDefault(l[0], Map.of()), previousPlatforms.getOrDefault(l[0], Map.of())));
        }
        Map<String, Long> visitors = new java.util.LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(platform, 'unknown') p, COUNT(DISTINCT visitor_id) FROM funnel_events"
                        + " WHERE day BETWEEN ? AND ? GROUP BY p ORDER BY 2 DESC",
                rs -> { visitors.put(rs.getString(1), rs.getLong(2)); }, date.minusDays(29), date);
        return new Funnel(date, compare, steps, visitors);
    }

    /**
     * Per step, per platform, for one day. App steps carry the platform the app
     * reported; orders don't store one, so an order counts under the platform
     * that customer's phone was last seen using in the app (on or before that
     * day) — "unknown" if they never logged in to the app.
     */
    private Map<String, Map<String, Long>> platformCounts(LocalDate day) {
        Map<String, Map<String, Long>> out = new java.util.HashMap<>();
        jdbc.query("SELECT stage, COALESCE(platform, 'unknown') p, COUNT(*) FROM funnel_events WHERE day = ? GROUP BY stage, p",
                rs -> {
                    out.computeIfAbsent(rs.getString(1), k -> new java.util.TreeMap<>()).put(rs.getString(2), rs.getLong(3));
                }, day);
        Map<String, String> platformOfPhone = new java.util.HashMap<>();
        jdbc.query("SELECT phone, platform FROM funnel_events WHERE phone IS NOT NULL AND platform IS NOT NULL"
                        + " AND day <= ? ORDER BY created_at",
                rs -> { platformOfPhone.put(rs.getString(1), rs.getString(2)); }, day); // latest wins
        for (Order o : onlineOrders(day)) {
            String p = platformOfPhone.getOrDefault(o.getMobileNumber(), "unknown");
            out.computeIfAbsent("ORDER_PLACED", k -> new java.util.TreeMap<>()).merge(p, 1L, Long::sum);
            if (o.getOrderStatus() == OrderStatus.DELIVERED) {
                out.computeIfAbsent("DELIVERED", k -> new java.util.TreeMap<>()).merge(p, 1L, Long::sum);
            }
        }
        return out;
    }

    /** Online orders placed on [day]. order_date holds Indian wall-clock time. */
    private List<Order> onlineOrders(LocalDate day) {
        return orderRepo.findByDateRange(day.atStartOfDay(), day.plusDays(1).atStartOfDay().minusNanos(1)).stream()
                .filter(o -> o.getOrderType() == OrderType.ONLINE)
                .toList();
    }

    private Map<String, Long> counts(LocalDate day) {
        Map<String, Long> m = new java.util.HashMap<>();
        Map<FunnelEvent.Stage, Long> stages = new EnumMap<>(FunnelEvent.Stage.class);
        for (Object[] row : funnelRepo.countByStage(day)) {
            stages.put((FunnelEvent.Stage) row[0], (Long) row[1]);
        }
        stages.forEach((s, n) -> m.put(s.name(), n));

        List<Order> online = onlineOrders(day);
        m.put("ORDER_PLACED", (long) online.size());
        m.put("DELIVERED", online.stream().filter(o -> o.getOrderStatus() == OrderStatus.DELIVERED).count());
        return m;
    }
}
