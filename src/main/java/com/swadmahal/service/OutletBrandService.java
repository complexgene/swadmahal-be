package com.swadmahal.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;

/**
 * Outlets (brands) sold through the Swadmahal app: Swadmahal, Yum Veg
 * Restaurant, Oye Tandoors… All cook in the same kitchen with the same staff,
 * riders and payment account — an outlet is just which brand a menu item
 * belongs to, so customers can browse by outlet and mix them in one order.
 * (Opening hours live in OutletService / "/outlet" and apply to all.)
 *
 * A hidden outlet (active = false) and its items are left off the customer
 * menu, so a new outlet can be set up before it goes live.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutletBrandService {

    public static final String DEFAULT_OUTLET = "swadmahal";

    private final JdbcTemplate jdbc;

    /**
     * ratingMode: AUTO = the kitchen's real average from customer feedback
     * (shown only when it's at least {@link #MIN_SHOWN_RATING}), CUSTOM = the
     * owner's ratingValue, HIDDEN = no rating on this outlet.
     */
    public record Outlet(String id, String name, String tagline, String logo, boolean vegOnly,
                         boolean active, int sortOrder, String ratingMode, Double ratingValue,
                         String fssaiLicense, String legalName, String legalAddress) {}

    public static final double MIN_SHOWN_RATING = 4.6;

    /** Column names spelled out: the table has grown (rating, FSSAI…) since it was created. */
    private static final String INSERT_OUTLET =
            "INSERT INTO outlets (id, name, tagline, logo, veg_only, active, sort_order) VALUES (?,?,?,?,?,?,?)";

    @PostConstruct
    public void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS outlets (
                  id VARCHAR(32) PRIMARY KEY,
                  name VARCHAR(80) NOT NULL,
                  tagline VARCHAR(160),
                  logo VARCHAR(500),
                  veg_only BOOLEAN NOT NULL DEFAULT FALSE,
                  active BOOLEAN NOT NULL DEFAULT TRUE,
                  sort_order INT NOT NULL DEFAULT 0
                )""");
        jdbc.execute("ALTER TABLE outlets ADD COLUMN IF NOT EXISTS rating_mode VARCHAR(8) NOT NULL DEFAULT 'AUTO'");
        jdbc.execute("ALTER TABLE outlets ADD COLUMN IF NOT EXISTS rating_value DECIMAL(2,1)");
        // Shown to customers behind the ⓘ next to the outlet name (FSSAI rules).
        jdbc.execute("ALTER TABLE outlets ADD COLUMN IF NOT EXISTS fssai_license VARCHAR(14)");
        jdbc.execute("ALTER TABLE outlets ADD COLUMN IF NOT EXISTS legal_name VARCHAR(120)");
        jdbc.execute("ALTER TABLE outlets ADD COLUMN IF NOT EXISTS legal_address VARCHAR(300)");
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM outlets", Integer.class);
        if (n != null && n > 0) return;
        jdbc.update(INSERT_OUTLET, DEFAULT_OUTLET, "Swadmahal",
                "Bengali · North Indian · Thalis & Biryani", null, false, true, 1);
        jdbc.update(INSERT_OUTLET, "yum-veg", "Yum Veg Restaurant",
                "North Indian · Chinese", null, true, false, 2);
        jdbc.update(INSERT_OUTLET, "oye-tandoors", "Oye Tandoors",
                "Tandoor · Kebabs · Rolls", null, false, false, 3);
        log.info("[Outlets] seeded Swadmahal (live), Yum Veg Restaurant and Oye Tandoors (hidden)");
    }

    public List<Outlet> all() {
        return jdbc.query("SELECT id, name, tagline, logo, veg_only, active, sort_order, rating_mode, rating_value, "
                        + "fssai_license, legal_name, legal_address FROM outlets ORDER BY sort_order, name",
                (rs, i) -> new Outlet(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5), rs.getBoolean(6), rs.getInt(7), rs.getString(8),
                        rs.getObject(9) == null ? null : rs.getDouble(9),
                        rs.getString(10), rs.getString(11), rs.getString(12)));
    }

    public List<Outlet> active() {
        return all().stream().filter(Outlet::active).toList();
    }

    public Set<String> activeIds() {
        Set<String> ids = new HashSet<>();
        for (Outlet o : active()) ids.add(o.id());
        ids.add(DEFAULT_OUTLET); // never hide the main menu by accident
        return ids;
    }

    public boolean exists(String id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM outlets WHERE id = ?", Integer.class, id);
        return n != null && n > 0;
    }

    public Outlet create(String name, String tagline, boolean vegOnly) {
        if (name == null || name.isBlank() || name.length() > 80) throw new IllegalArgumentException("Name: 1–80 characters");
        String id = slug(name);
        for (int i = 2; exists(id); i++) id = slug(name) + "-" + i;
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(sort_order), 0) FROM outlets", Integer.class);
        jdbc.update(INSERT_OUTLET, id, name.strip(),
                tagline == null ? null : tagline.strip(), null, vegOnly, false, (max == null ? 0 : max) + 1);
        String created = id;
        return all().stream().filter(o -> o.id().equals(created)).findFirst().orElseThrow();
    }

    public void update(String id, Map<String, Object> body) {
        if (!exists(id)) throw new IllegalArgumentException("Unknown outlet");
        if (body.get("name") instanceof String name) {
            if (name.isBlank() || name.length() > 80) throw new IllegalArgumentException("Name: 1–80 characters");
            jdbc.update("UPDATE outlets SET name = ? WHERE id = ?", name.strip(), id);
        }
        if (body.containsKey("tagline")) {
            String t = (String) body.get("tagline");
            jdbc.update("UPDATE outlets SET tagline = ? WHERE id = ?", t == null || t.isBlank() ? null : t.strip(), id);
        }
        if (body.containsKey("logo")) {
            String l = (String) body.get("logo");
            jdbc.update("UPDATE outlets SET logo = ? WHERE id = ?", l == null || l.isBlank() ? null : l.strip(), id);
        }
        if (body.get("vegOnly") instanceof Boolean v) jdbc.update("UPDATE outlets SET veg_only = ? WHERE id = ?", v, id);
        if (body.get("active") instanceof Boolean a) {
            if (!a && DEFAULT_OUTLET.equals(id)) throw new IllegalArgumentException("Swadmahal can't be hidden");
            jdbc.update("UPDATE outlets SET active = ? WHERE id = ?", a, id);
        }
        if (body.containsKey("fssaiLicense")) {
            String f = body.get("fssaiLicense") == null ? "" : ((String) body.get("fssaiLicense")).replaceAll("\\s", "");
            if (!f.isEmpty() && !f.matches("\\d{14}")) throw new IllegalArgumentException("FSSAI license number is 14 digits");
            jdbc.update("UPDATE outlets SET fssai_license = ? WHERE id = ?", f.isEmpty() ? null : f, id);
        }
        if (body.containsKey("legalName")) {
            String t = (String) body.get("legalName");
            if (t != null && t.strip().length() > 120) throw new IllegalArgumentException("Legal name: up to 120 characters");
            jdbc.update("UPDATE outlets SET legal_name = ? WHERE id = ?", t == null || t.isBlank() ? null : t.strip(), id);
        }
        if (body.containsKey("legalAddress")) {
            String t = (String) body.get("legalAddress");
            if (t != null && t.strip().length() > 300) throw new IllegalArgumentException("Address: up to 300 characters");
            jdbc.update("UPDATE outlets SET legal_address = ? WHERE id = ?", t == null || t.isBlank() ? null : t.strip(), id);
        }
        if (body.get("sortOrder") instanceof Number n) jdbc.update("UPDATE outlets SET sort_order = ? WHERE id = ?", n.intValue(), id);
        if (body.get("ratingMode") instanceof String mode) {
            if (!Set.of("AUTO", "CUSTOM", "HIDDEN").contains(mode)) throw new IllegalArgumentException("ratingMode: AUTO, CUSTOM or HIDDEN");
            if ("CUSTOM".equals(mode) && !(body.get("ratingValue") instanceof Number)) {
                throw new IllegalArgumentException("Enter the rating to show");
            }
            jdbc.update("UPDATE outlets SET rating_mode = ? WHERE id = ?", mode, id);
        }
        if (body.get("ratingValue") instanceof Number v) {
            double r = Math.round(v.doubleValue() * 10) / 10.0;
            if (r < 1 || r > 5) throw new IllegalArgumentException("Rating must be between 1.0 and 5.0");
            jdbc.update("UPDATE outlets SET rating_value = ? WHERE id = ?", r, id);
        }
    }

    /** The kitchen's real average rating from customer feedback, or null with no ratings yet. */
    public Double kitchenRating() {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT COUNT(service_rating) AS n, AVG(service_rating) AS avg FROM feedback WHERE service_rating > 0");
        long count = ((Number) row.get("n")).longValue();
        if (count == 0 || row.get("avg") == null) return null;
        return Math.round(((Number) row.get("avg")).doubleValue() * 10) / 10.0;
    }

    /** Rating the customer app shows for this outlet, or null for none. */
    public static Double shownRating(Outlet o, Double kitchen) {
        return switch (o.ratingMode() == null ? "AUTO" : o.ratingMode()) {
            case "CUSTOM" -> o.ratingValue();
            case "HIDDEN" -> null;
            default -> kitchen != null && kitchen >= MIN_SHOWN_RATING ? kitchen : null;
        };
    }

    static String slug(String name) {
        String s = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.isEmpty()) s = "outlet";
        return s.length() > 28 ? s.substring(0, 28) : s;
    }
}
