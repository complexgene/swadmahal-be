package com.swadmahal.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Counts who tapped our customer push notifications. Every tracked push
 * carries data {"nid": sendId}; the customer app reports the tap to
 * POST /v1/notifications/opened. Stats: sent → opened → ordered within 3h.
 *
 * "who" identifies a recipient: the phone number for logged-in customers,
 * "v:<visitorId>" for app installs that haven't logged in.
 */
@Service
@RequiredArgsConstructor
public class NotificationTrackingService {

    private final JdbcTemplate jdbc;

    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    public void createTables() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS push_sends (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  kind VARCHAR(16) NOT NULL,
                  slot VARCHAR(16),
                  title VARCHAR(200),
                  body VARCHAR(1000),
                  created_at DATETIME NOT NULL,
                  INDEX idx_push_sends_created (created_at)
                )""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS push_recipients (
                  send_id BIGINT NOT NULL,
                  who VARCHAR(80) NOT NULL,
                  phone VARCHAR(15),
                  message_id BIGINT,
                  PRIMARY KEY (send_id, who),
                  INDEX idx_push_recipients_who (who)
                )""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS push_opens (
                  send_id BIGINT NOT NULL,
                  who VARCHAR(80) NOT NULL,
                  opened_at DATETIME NOT NULL,
                  PRIMARY KEY (send_id, who)
                )""");
    }

    public record Recipient(String who, String phone, Long messageId) {}

    /** Creates the send row; returns its id (put it in the push data as "nid"). */
    public long newSend(String kind, String slot, String title, String body) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO push_sends (kind, slot, title, body, created_at) VALUES (?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, kind);
            ps.setString(2, slot);
            ps.setString(3, truncate(title, 200));
            ps.setString(4, truncate(body, 1000));
            ps.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now()));
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    public void addRecipients(long sendId, Collection<Recipient> recipients) {
        if (recipients.isEmpty()) return;
        jdbc.batchUpdate("INSERT IGNORE INTO push_recipients (send_id, who, phone, message_id) VALUES (?,?,?,?)",
                recipients.stream().map(r -> new Object[]{sendId, r.who(), r.phone(), r.messageId()}).toList());
    }

    public static Map<String, String> data(long sendId) {
        return Map.of("nid", String.valueOf(sendId));
    }

    /** From the customer app when a notification is tapped. Returns false for an unknown send. */
    public boolean opened(long sendId, String phone, String visitorId) {
        String who = phone != null && phone.matches("[6-9]\\d{9}") ? phone
                : visitorId != null && !visitorId.isBlank() ? "v:" + truncate(visitorId, 64) : null;
        if (who == null) return false;
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM push_sends WHERE id = ?", Integer.class, sendId);
        if (exists == null || exists == 0) return false;
        jdbc.update("INSERT IGNORE INTO push_opens (send_id, who, opened_at) VALUES (?,?,?)",
                sendId, who, LocalDateTime.now());
        return true;
    }

    /** Recent sends, newest first: recipients, opened, ordered within 3h of the send. */
    public List<Map<String, Object>> stats(int days) {
        return jdbc.queryForList("""
                SELECT s.id, s.kind, s.slot, s.title, s.body, s.created_at AS sentAt,
                       (SELECT COUNT(*) FROM push_recipients r WHERE r.send_id = s.id) AS recipients,
                       (SELECT COUNT(*) FROM push_opens o WHERE o.send_id = s.id) AS opened,
                       (SELECT COUNT(DISTINCT r.phone) FROM push_recipients r
                          JOIN orders od ON od.mobile_number = r.phone
                         WHERE r.send_id = s.id AND od.order_status <> 'CANCELLED'
                           AND od.order_date >= s.created_at
                           AND od.order_date < s.created_at + INTERVAL 3 HOUR) AS ordered
                FROM push_sends s
                WHERE s.created_at >= NOW() - INTERVAL ? DAY AND s.kind <> 'TEST'
                ORDER BY s.created_at DESC
                LIMIT 200""", days);
    }

    /** Per meal-nudge message over the last N days: sent / opened. */
    public Map<Long, long[]> messageStats(int days) {
        Map<Long, long[]> out = new HashMap<>();
        jdbc.query("""
                SELECT r.message_id, COUNT(*) AS sent, COUNT(o.who) AS opened
                FROM push_recipients r
                JOIN push_sends s ON s.id = r.send_id
                LEFT JOIN push_opens o ON o.send_id = r.send_id AND o.who = r.who
                WHERE r.message_id IS NOT NULL AND s.created_at >= NOW() - INTERVAL ? DAY
                GROUP BY r.message_id""", rs -> {
            out.put(rs.getLong(1), new long[]{rs.getLong(2), rs.getLong(3)});
        }, days);
        return out;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
