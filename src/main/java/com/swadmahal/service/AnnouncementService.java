package com.swadmahal.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Announcement pop-ups: a picture, a short message and a button, shown when a
 * customer opens the app. Made in the partner app (Settings → Announcements),
 * so a new one needs no app release.
 *
 * <ul>
 *   <li>Only one shows at a time: the newest switched-on one whose dates cover
 *       now and whose audience includes this customer.</li>
 *   <li>frequency: ONCE (until the announcement changes), DAILY, ALWAYS (every
 *       app open). The app remembers what it has shown; the server only says
 *       which announcement is current and how often it may repeat.</li>
 *   <li>audience: ALL, NEW (no app order yet, or not logged in), ORDERED
 *       (has ordered on the app at least once).</li>
 *   <li>action: NONE (button just closes), OUTLET (opens that restaurant's
 *       menu), URL (opens a link).</li>
 * </ul>
 * Times are stored in IST, like the rest of the database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementService {

    public static final Set<String> FREQUENCIES = Set.of("ONCE", "DAILY", "ALWAYS");
    public static final Set<String> AUDIENCES = Set.of("ALL", "NEW", "ORDERED");
    public static final Set<String> ACTIONS = Set.of("NONE", "OUTLET", "URL");

    private final JdbcTemplate jdbc;
    private final ProfitFloor floor;

    public record Announcement(long id, String title, String body, String imageUrl, String buttonText,
                               String action, String actionValue, LocalDateTime startsAt, LocalDateTime endsAt,
                               String frequency, String audience, boolean active, int views, int taps,
                               LocalDateTime updatedAt, boolean celebrate) {

        /** Changes whenever the content changes, so a ONCE pop-up shows again after an edit. */
        public String version() {
            return id + "-" + (updatedAt == null ? 0 : updatedAt.withNano(0).hashCode());
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("version", version());
            m.put("title", title);
            m.put("body", body);
            m.put("imageUrl", imageUrl);
            m.put("buttonText", buttonText);
            m.put("action", action);
            m.put("actionValue", actionValue);
            m.put("startsAt", startsAt == null ? null : startsAt.toString());
            m.put("endsAt", endsAt == null ? null : endsAt.toString());
            m.put("frequency", frequency);
            m.put("audience", audience);
            m.put("active", active);
            m.put("celebrate", celebrate);
            m.put("views", views);
            m.put("taps", taps);
            return m;
        }
    }

    private static final RowMapper<Announcement> ROW = (rs, i) -> new Announcement(
            rs.getLong("id"), rs.getString("title"), rs.getString("body"), rs.getString("image_url"),
            rs.getString("button_text"), rs.getString("action"), rs.getString("action_value"),
            ts(rs.getTimestamp("starts_at")), ts(rs.getTimestamp("ends_at")),
            rs.getString("frequency"), rs.getString("audience"), rs.getBoolean("active"),
            rs.getInt("views"), rs.getInt("taps"), ts(rs.getTimestamp("updated_at")), rs.getBoolean("celebrate"));

    private static LocalDateTime ts(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    @PostConstruct
    void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS announcements (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  title VARCHAR(80),
                  body VARCHAR(400),
                  image_url VARCHAR(500),
                  button_text VARCHAR(30),
                  action VARCHAR(10) NOT NULL DEFAULT 'NONE',
                  action_value VARCHAR(300),
                  starts_at DATETIME NULL,
                  ends_at DATETIME NULL,
                  frequency VARCHAR(10) NOT NULL DEFAULT 'ONCE',
                  audience VARCHAR(10) NOT NULL DEFAULT 'ALL',
                  active BOOLEAN NOT NULL DEFAULT FALSE,
                  views INT NOT NULL DEFAULT 0,
                  taps INT NOT NULL DEFAULT 0,
                  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        // 🎉 confetti when the pop-up opens
        jdbc.execute("ALTER TABLE announcements ADD COLUMN IF NOT EXISTS celebrate BOOLEAN NOT NULL DEFAULT FALSE");
    }

    public List<Announcement> all() {
        return jdbc.query("SELECT * FROM announcements ORDER BY id DESC", ROW);
    }

    public Optional<Announcement> find(long id) {
        return jdbc.query("SELECT * FROM announcements WHERE id = ?", ROW, id).stream().findFirst();
    }

    /** The pop-up for this customer right now, if any. [phone] is null when not logged in. */
    public Optional<Announcement> current(String phone, LocalDateTime now) {
        String stage = null; // computed only if an announcement needs it
        for (Announcement a : jdbc.query("SELECT * FROM announcements WHERE active = TRUE ORDER BY id DESC", ROW)) {
            if (a.startsAt() != null && now.isBefore(a.startsAt())) continue;
            if (a.endsAt() != null && !now.isBefore(a.endsAt())) continue;
            if (!"ALL".equals(a.audience())) {
                if (stage == null) stage = isNew(phone) ? "NEW" : "ORDERED";
                if (!a.audience().equals(stage)) continue;
            }
            if (isBlank(a.title()) && isBlank(a.body()) && isBlank(a.imageUrl())) continue;
            return Optional.of(a);
        }
        return Optional.empty();
    }

    private boolean isNew(String phone) {
        if (phone == null || phone.isBlank()) return true;
        return floor.stage(phone) == ProfitFloor.Stage.FIRST;
    }

    public Announcement create(Map<String, Object> body) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement("INSERT INTO announcements (active) VALUES (FALSE)",
                    Statement.RETURN_GENERATED_KEYS);
            return ps;
        }, key);
        long id = Objects.requireNonNull(key.getKey()).longValue();
        try {
            update(id, body);
        } catch (IllegalArgumentException e) {
            jdbc.update("DELETE FROM announcements WHERE id = ?", id);
            throw e;
        }
        return find(id).orElseThrow();
    }

    public Announcement update(long id, Map<String, Object> b) {
        Announcement before = find(id).orElseThrow(() -> new NoSuchElementException("No such announcement"));
        // Check the link before saving anything.
        String action = b.get("action") instanceof String s ? s.trim().toUpperCase() : before.action();
        String value = b.containsKey("actionValue") ? (b.get("actionValue") == null ? null : b.get("actionValue").toString().strip())
                : before.actionValue();
        if ("URL".equals(action) && !isBlank(value) && !value.matches("(?i)^(https?://|tel:|upi:|whatsapp:).+")) {
            throw new IllegalArgumentException("Link must start with https://");
        }
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        text(b, "title", "title", 80, sets, args);
        text(b, "body", "body", 400, sets, args);
        text(b, "imageUrl", "image_url", 500, sets, args);
        text(b, "buttonText", "button_text", 30, sets, args);
        text(b, "actionValue", "action_value", 300, sets, args);
        choice(b, "action", ACTIONS, sets, args);
        choice(b, "frequency", FREQUENCIES, sets, args);
        choice(b, "audience", AUDIENCES, sets, args);
        time(b, "startsAt", "starts_at", sets, args);
        time(b, "endsAt", "ends_at", sets, args);
        if (b.get("active") instanceof Boolean on) { sets.add("active = ?"); args.add(on); }
        if (b.get("celebrate") instanceof Boolean c) { sets.add("celebrate = ?"); args.add(c); }
        if (!sets.isEmpty()) {
            sets.add("updated_at = ?");
            args.add(Timestamp.valueOf(LocalDateTime.now(FunnelService.IST)));
            args.add(id);
            jdbc.update("UPDATE announcements SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
        }
        Announcement a = find(id).orElseThrow();
        validate(a);
        return a;
    }

    private static void validate(Announcement a) {
        if ("URL".equals(a.action()) && !isBlank(a.actionValue())
                && !a.actionValue().matches("(?i)^(https?://|tel:|upi:|whatsapp:).+")) {
            throw new IllegalArgumentException("Link must start with https://");
        }
        if (a.startsAt() != null && a.endsAt() != null && !a.endsAt().isAfter(a.startsAt())) {
            throw new IllegalArgumentException("End must be after start");
        }
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM announcements WHERE id = ?", id);
    }

    /** The app showed it (view) or the customer tapped its button (tap). */
    public void count(long id, boolean tap) {
        jdbc.update(tap ? "UPDATE announcements SET taps = taps + 1 WHERE id = ?"
                : "UPDATE announcements SET views = views + 1 WHERE id = ?", id);
    }

    // ── field helpers ──────────────────────────────────────────────────────

    private static void text(Map<String, Object> b, String key, String col, int max, List<String> sets, List<Object> args) {
        if (!b.containsKey(key)) return;
        Object v = b.get(key);
        String s = v == null ? null : v.toString().strip();
        if (s != null && s.isEmpty()) s = null;
        if (s != null && s.length() > max) throw new IllegalArgumentException(key + ": up to " + max + " characters");
        sets.add(col + " = ?");
        args.add(s);
    }

    private static void choice(Map<String, Object> b, String key, Set<String> allowed, List<String> sets, List<Object> args) {
        if (!(b.get(key) instanceof String s)) return;
        String v = s.trim().toUpperCase();
        if (!allowed.contains(v)) throw new IllegalArgumentException(key + ": one of " + allowed);
        sets.add(key + " = ?");
        args.add(v);
    }

    /** "2027-01-02T10:00" (IST) or null/"" to clear. */
    private static void time(Map<String, Object> b, String key, String col, List<String> sets, List<Object> args) {
        if (!b.containsKey(key)) return;
        Object v = b.get(key);
        LocalDateTime t = null;
        if (v != null && !v.toString().isBlank()) {
            try {
                String s = v.toString().trim();
                t = LocalDateTime.parse(s.length() == 16 ? s + ":00" : s.length() > 19 ? s.substring(0, 19) : s);
            } catch (Exception e) {
                throw new IllegalArgumentException(key + ": use 2027-01-02T10:00");
            }
        }
        sets.add(col + " = ?");
        args.add(t == null ? null : Timestamp.valueOf(t));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
