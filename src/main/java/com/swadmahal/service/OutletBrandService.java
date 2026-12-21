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

    public record Outlet(String id, String name, String tagline, String logo, boolean vegOnly,
                         boolean active, int sortOrder) {}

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
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM outlets", Integer.class);
        if (n != null && n > 0) return;
        jdbc.update("INSERT INTO outlets VALUES (?,?,?,?,?,?,?)", DEFAULT_OUTLET, "Swadmahal",
                "Bengali · North Indian · Thalis & Biryani", null, false, true, 1);
        jdbc.update("INSERT INTO outlets VALUES (?,?,?,?,?,?,?)", "yum-veg", "Yum Veg Restaurant",
                "Pure veg · North Indian · Chinese", null, true, false, 2);
        jdbc.update("INSERT INTO outlets VALUES (?,?,?,?,?,?,?)", "oye-tandoors", "Oye Tandoors",
                "Tandoor · Kebabs · Rolls", null, false, false, 3);
        log.info("[Outlets] seeded Swadmahal (live), Yum Veg Restaurant and Oye Tandoors (hidden)");
    }

    public List<Outlet> all() {
        return jdbc.query("SELECT id, name, tagline, logo, veg_only, active, sort_order FROM outlets ORDER BY sort_order, name",
                (rs, i) -> new Outlet(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5), rs.getBoolean(6), rs.getInt(7)));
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
        jdbc.update("INSERT INTO outlets VALUES (?,?,?,?,?,?,?)", id, name.strip(),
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
        if (body.get("sortOrder") instanceof Number n) jdbc.update("UPDATE outlets SET sort_order = ? WHERE id = ?", n.intValue(), id);
    }

    static String slug(String name) {
        String s = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.isEmpty()) s = "outlet";
        return s.length() > 28 ? s.substring(0, 28) : s;
    }
}
