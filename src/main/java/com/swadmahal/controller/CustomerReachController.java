package com.swadmahal.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import com.swadmahal.service.CampaignService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

/**
 * GET /v1/audit/customers/reach — for the partner app's Reach tab: how many
 * customers can get a push, and every known customer who can't (no push
 * token), so staff can send them the app link by WhatsApp/SMS from their own
 * phone. "Known" = ordered (online or dine-in with a number) or logged in.
 */
@RestController
@RequestMapping("/audit/customers")
@RequiredArgsConstructor
public class CustomerReachController {

    private final JdbcTemplate jdbc;

    /**
     * app: PUSH (app registered for notifications), APP_NO_PUSH (logged in
     * but no push token), NO_APP (never logged in). platform: "android",
     * "ios" or null (never seen in the app since phone types were recorded).
     */
    public record Person(String phone, String name, int orders, int onlineOrders, int dineInOrders,
                         String lastOrder, Integer daysSinceLastOrder, boolean loggedIn, String app,
                         boolean iosWaitlist, String platform) {}

    /**
     * guestPlatforms: app installs registered for notifications without a
     * login, by phone type ("android"/"ios"/"unknown"); guestLastSeenDays:
     * days since the most recent of them opened the app.
     */
    public record Reach(int canNotify, int cannotNotify, List<Person> withoutPush, List<Person> customers,
                        int guestDevices, Map<String, Integer> guestPlatforms, Integer guestLastSeenDays) {}

    private final CampaignService campaignService;

    @GetMapping("/reach")
    public ResponseEntity<Reach> reach() {
        Set<String> withToken = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM customer_fcm_tokens", String.class));
        Set<String> loggedIn = new HashSet<>(jdbc.queryForList("SELECT phone FROM customers", String.class));

        Map<String, Person> people = new LinkedHashMap<>();
        jdbc.query("""
                SELECT mobile_number, MAX(customer_name) AS name, COUNT(*) AS n,
                       SUM(order_type = 'ONLINE') AS online, SUM(order_type = 'DINE_IN') AS dine,
                       MAX(order_date) AS last, DATEDIFF(CURDATE(), MAX(order_date)) AS days
                FROM orders
                WHERE mobile_number REGEXP '^[6-9][0-9]{9}$' AND order_status <> 'CANCELLED'
                GROUP BY mobile_number
                ORDER BY MAX(order_date) DESC""", rs -> {
            String phone = rs.getString("mobile_number");
            people.put(phone, person(phone, rs.getString("name"), rs.getInt("n"), rs.getInt("online"),
                    rs.getInt("dine"), rs.getString("last") != null ? rs.getString("last").substring(0, 10) : null,
                    rs.getInt("days"), loggedIn.contains(phone), withToken.contains(phone)));
        });
        jdbc.query("SELECT phone, name FROM customers WHERE phone REGEXP '^[6-9][0-9]{9}$'", rs -> {
            String phone = rs.getString("phone");
            people.putIfAbsent(phone, person(phone, rs.getString("name"), 0, 0, 0, null, null, true,
                    withToken.contains(phone)));
        });
        // iPhone waitlist (website "Notify me"): flag known customers, add the rest.
        Set<String> waitlist = new HashSet<>();
        jdbc.query("SELECT phone, name FROM ios_waitlist", rs -> {
            String phone = rs.getString("phone");
            waitlist.add(phone);
            people.putIfAbsent(phone, person(phone, rs.getString("name"), 0, 0, 0, null, null,
                    loggedIn.contains(phone), withToken.contains(phone)));
        });
        // Phone type: from the push token (app 1.0.42+), else the customer's
        // most recent app visit (funnel events carry the platform).
        Map<String, String> platforms = new HashMap<>();
        jdbc.query("""
                SELECT f.phone, f.platform FROM funnel_events f
                JOIN (SELECT phone, MAX(id) id FROM funnel_events
                      WHERE phone IS NOT NULL AND platform IS NOT NULL GROUP BY phone) last ON last.id = f.id""",
                rs -> { platforms.put(rs.getString(1), rs.getString(2)); });
        jdbc.query("SELECT mobile_number, platform FROM customer_fcm_tokens WHERE platform IS NOT NULL",
                rs -> { platforms.put(rs.getString(1), rs.getString(2)); });
        people.replaceAll((phone, p) -> new Person(p.phone(), p.name(), p.orders(), p.onlineOrders(),
                p.dineInOrders(), p.lastOrder(), p.daysSinceLastOrder(), p.loggedIn(), p.app(),
                waitlist.contains(phone), platforms.get(phone)));
        people.remove("9999999999");                       // App Store reviewer test account

        List<Person> all = new ArrayList<>(people.values());
        List<Person> without = all.stream().filter(p -> !"PUSH".equals(p.app())).toList();
        Map<String, Integer> guestPlatforms = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(platform, 'unknown') p, COUNT(*) n FROM guest_push_devices GROUP BY p",
                rs -> { guestPlatforms.put(rs.getString("p"), rs.getInt("n")); });
        Integer guestLastSeenDays = jdbc.queryForObject(
                "SELECT DATEDIFF(CURDATE(), MAX(updated_at)) FROM guest_push_devices", Integer.class);
        return ResponseEntity.ok(new Reach(all.size() - without.size(), without.size(), without, all,
                campaignService.guestDeviceCount(), guestPlatforms, guestLastSeenDays));
    }

    private static Person person(String phone, String name, int orders, int online, int dine, String last,
                                 Integer days, boolean loggedIn, boolean hasToken) {
        return new Person(phone, name, orders, online, dine, last, days, loggedIn,
                hasToken ? "PUSH" : loggedIn ? "APP_NO_PUSH" : "NO_APP", false, null);
    }

    /**
     * POST /v1/audit/customers/message {phones[], title, message, dryRun}
     * Push for customers with the app, SMS for the rest; dryRun only counts.
     */
    @PostMapping("/message")
    public ResponseEntity<?> message(@RequestBody Map<String, Object> body) {
        try {
            @SuppressWarnings("unchecked")
            List<String> phones = (List<String>) body.getOrDefault("phones", List.of());
            return ResponseEntity.ok(campaignService.send(phones, (String) body.get("title"),
                    (String) body.get("message"), Boolean.TRUE.equals(body.get("dryRun")),
                    Boolean.TRUE.equals(body.get("includeGuests"))));
        } catch (IllegalArgumentException | ClassCastException e) {
            return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }
}
