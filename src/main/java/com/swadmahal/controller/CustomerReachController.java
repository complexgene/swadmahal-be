package com.swadmahal.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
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

    public record Person(String phone, String name, int orders, String lastOrder, boolean loggedIn) {}

    public record Reach(int canNotify, int cannotNotify, List<Person> withoutPush) {}

    @GetMapping("/reach")
    public ResponseEntity<Reach> reach() {
        Set<String> withToken = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT mobile_number FROM customer_fcm_tokens", String.class));
        Set<String> loggedIn = new HashSet<>(jdbc.queryForList("SELECT phone FROM customers", String.class));

        Map<String, Person> people = new LinkedHashMap<>();
        jdbc.query("""
                SELECT mobile_number, MAX(customer_name) AS name, COUNT(*) AS n, MAX(order_date) AS last
                FROM orders
                WHERE mobile_number REGEXP '^[6-9][0-9]{9}$'
                GROUP BY mobile_number
                ORDER BY MAX(order_date) DESC""", rs -> {
            String phone = rs.getString("mobile_number");
            people.put(phone, new Person(phone, rs.getString("name"), rs.getInt("n"),
                    rs.getString("last") != null ? rs.getString("last").substring(0, 10) : null,
                    loggedIn.contains(phone)));
        });
        jdbc.query("SELECT phone, name, created_at FROM customers WHERE phone REGEXP '^[6-9][0-9]{9}$'", rs -> {
            String phone = rs.getString("phone");
            people.putIfAbsent(phone, new Person(phone, rs.getString("name"), 0, null, true));
        });
        people.remove("9999999999");                       // App Store reviewer test account

        List<Person> without = people.values().stream().filter(p -> !withToken.contains(p.phone())).toList();
        int canNotify = (int) people.keySet().stream().filter(withToken::contains).count();
        return ResponseEntity.ok(new Reach(canNotify, without.size(), without));
    }
}
