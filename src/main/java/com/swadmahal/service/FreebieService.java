package com.swadmahal.service;

import com.swadmahal.model.Order;
import com.swadmahal.model.OrderItem;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Freebies: "Free Masala Coke on orders above ₹199" — per outlet, a menu item
 * given free once that outlet's items in an online order reach the minimum.
 * Several freebies at an outlet = a choice: the customer picks one in the
 * cart (any whose minimum their items reach). The server checks the pick and
 * adds it to the order itself (₹0 line, "(FREE)"), so it can't be faked.
 * One freebie per outlet per order. A master switch turns all freebies off;
 * their food cost counts towards the offer budget, and they pause once that
 * budget is used up.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FreebieService {

    /** Food cost when the item has no cost price set: share of its online price. */
    static final double DEFAULT_COST_SHARE = 0.4;

    private final JdbcTemplate jdbc;
    private final MenuService menuService;
    private final OfferBudget budget;

    @PostConstruct
    public void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS freebies (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  outlet_id VARCHAR(32) NOT NULL,
                  menu_item_id VARCHAR(255) NOT NULL,
                  min_order INT NOT NULL,
                  first_order_only BOOLEAN NOT NULL DEFAULT FALSE,
                  active BOOLEAN NOT NULL DEFAULT TRUE,
                  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        jdbc.execute("ALTER TABLE promobot_settings ADD COLUMN IF NOT EXISTS freebies_enabled BOOLEAN NOT NULL DEFAULT TRUE");
    }

    /** Master switch for all freebies (partner app). */
    public boolean enabled() {
        try {
            Boolean b = jdbc.queryForObject("SELECT freebies_enabled FROM promobot_settings WHERE id = 1", Boolean.class);
            return b == null || b;
        } catch (Exception e) {
            return true;
        }
    }

    public void setEnabled(boolean on) {
        jdbc.update("UPDATE promobot_settings SET freebies_enabled = ? WHERE id = 1", on);
    }

    /** All freebies with their item's name, image and online price (partner app). */
    public List<Map<String, Object>> all() {
        return jdbc.queryForList("""
                SELECT f.id, f.outlet_id outletId, f.menu_item_id menuItemId, f.min_order minOrder,
                       f.first_order_only firstOrderOnly, f.active, m.name itemName, m.image image,
                       (m.active = 1 AND m.available_online = 1 AND COALESCE(m.out_of_stock, 0) = 0) itemAvailable
                FROM freebies f LEFT JOIN menu_items m ON m.id = f.menu_item_id
                ORDER BY f.outlet_id, f.min_order""").stream().map(this::withValue).toList();
    }

    /** What customers can get right now: active, item on the menu, budget not used up. */
    public List<Map<String, Object>> live() {
        if (!enabled()) return List.of();
        try {
            if (budget.status().usedUp()) return List.of();
        } catch (Exception ignored) {
            // budget unknown → freebies still shown
        }
        return all().stream()
                .filter(f -> truthy(f.get("active")) && truthy(f.get("itemAvailable")) && f.get("itemName") != null)
                .toList();
    }

    private Map<String, Object> withValue(Map<String, Object> row) {
        Map<String, Object> m = new LinkedHashMap<>(row);
        Integer price = menuService.effectivePrice(String.valueOf(row.get("menuItemId")), true);
        m.put("value", price == null ? 0 : price);
        m.put("active", truthy(row.get("active")));
        m.put("firstOrderOnly", truthy(row.get("firstOrderOnly")));
        m.put("itemAvailable", truthy(row.get("itemAvailable")));
        return m;
    }

    /**
     * Adds the freebies the customer picked ([chosen] freebie ids) to [items],
     * if the order qualifies for them, and records their value/cost on the
     * order. [firstOrder] = the customer has no earlier orders.
     */
    public void apply(Order order, List<OrderItem> items, boolean firstOrder, List<Long> chosen) {
        if (chosen == null || chosen.isEmpty()) return;
        List<Map<String, Object>> live = live();
        if (live.isEmpty()) return;
        Map<String, Double> outletTotals = new LinkedHashMap<>();
        for (OrderItem it : items) {
            outletTotals.merge(it.getOutletId() == null ? "swadmahal" : it.getOutletId(), it.getTotalPrice(), Double::sum);
        }
        double value = 0, cost = 0;
        List<OrderItem> added = new ArrayList<>();
        for (Map.Entry<String, Double> e : outletTotals.entrySet()) {
            Map<String, Object> best = pick(live, chosen, e.getKey(), e.getValue(), firstOrder);
            if (best == null) continue;
            String itemId = String.valueOf(best.get("menuItemId"));
            double v = ((Number) best.get("value")).doubleValue();
            Integer cp = menuService.costPrice(itemId);
            double c = cp != null ? cp : Math.round(v * DEFAULT_COST_SHARE);
            OrderItem it = new OrderItem();
            it.setOrder(order);
            it.setProductId(itemId);
            it.setProductName(best.get("itemName") + " (FREE)");
            it.setQuantity(1);
            it.setOutletId(e.getKey());
            it.setItemStatus("NEW");
            it.setDeliveryType("PARCEL");
            it.setUnitPrice(0.0);
            it.setTotalPrice(0.0);
            it.setUnitMrp(v);
            it.setUnitPacking(0.0);
            it.setUnitCost(c);
            it.setTotalCost(c);
            added.add(it);
            value += v;
            cost += c;
        }
        if (added.isEmpty()) return;
        items.addAll(added);
        order.setFreebieValue(value);
        order.setFreebieCost(cost);
        log.info("[Freebie] {} gets {} free item(s) worth ₹{}", order.getOrderId(), added.size(), value);
    }

    /** The customer's pick at this outlet, if this outlet's ₹ qualifies for it (first valid pick wins). */
    static Map<String, Object> pick(List<Map<String, Object>> live, List<Long> chosen, String outletId,
                                    double outletTotal, boolean firstOrder) {
        Map<String, Object> best = null;
        for (Map<String, Object> f : live) {
            if (!outletId.equals(f.get("outletId"))) continue;
            if (!chosen.contains(((Number) f.get("id")).longValue())) continue;
            if (truthy(f.get("firstOrderOnly")) && !firstOrder) continue;
            int min = ((Number) f.get("minOrder")).intValue();
            if (outletTotal < min) continue;
            if (best == null || min > ((Number) best.get("minOrder")).intValue()) best = f;
        }
        return best;
    }

    // ── partner app ────────────────────────────────────────────────────────

    public Map<String, Object> create(Map<String, Object> body) {
        String outletId = str(body.get("outletId"));
        String itemId = str(body.get("menuItemId"));
        int min = body.get("minOrder") instanceof Number n ? n.intValue() : -1;
        if (outletId == null || itemId == null) throw new IllegalArgumentException("Pick an outlet and an item");
        if (min < 0 || min > 100000) throw new IllegalArgumentException("Minimum order: ₹0–1,00,000");
        if (menuService.effectivePrice(itemId, true) == null) throw new IllegalArgumentException("Item not found");
        jdbc.update("INSERT INTO freebies (outlet_id, menu_item_id, min_order, first_order_only, active) VALUES (?,?,?,?,TRUE)",
                outletId, itemId, min, Boolean.TRUE.equals(body.get("firstOrderOnly")));
        return Map.of("ok", true);
    }

    public void update(long id, Map<String, Object> body) {
        if (body.get("active") instanceof Boolean b) jdbc.update("UPDATE freebies SET active = ? WHERE id = ?", b, id);
        if (body.get("firstOrderOnly") instanceof Boolean b) jdbc.update("UPDATE freebies SET first_order_only = ? WHERE id = ?", b, id);
        if (body.get("minOrder") instanceof Number n) {
            if (n.intValue() < 0 || n.intValue() > 100000) throw new IllegalArgumentException("Minimum order: ₹0–1,00,000");
            jdbc.update("UPDATE freebies SET min_order = ? WHERE id = ?", n.intValue(), id);
        }
        if (str(body.get("menuItemId")) != null) jdbc.update("UPDATE freebies SET menu_item_id = ? WHERE id = ?", str(body.get("menuItemId")), id);
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM freebies WHERE id = ?", id);
    }

    /** Freebies given in the last [days] days: orders, value to customers, food cost. */
    public Map<String, Object> stats(java.time.LocalDateTime from) {
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT COUNT(*) orders, COALESCE(SUM(freebie_value), 0) value, COALESCE(SUM(freebie_cost), 0) cost,
                       COALESCE(SUM(order_amount), 0) sales
                FROM orders WHERE order_date >= ? AND order_status <> 'CANCELLED' AND freebie_value > 0""", from);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orders", ((Number) r.get("orders")).intValue());
        m.put("value", Math.round(((Number) r.get("value")).doubleValue()));
        m.put("cost", Math.round(((Number) r.get("cost")).doubleValue()));
        m.put("sales", Math.round(((Number) r.get("sales")).doubleValue()));
        return m;
    }

    private static boolean truthy(Object o) {
        return o instanceof Boolean b ? b : o instanceof Number n && n.intValue() != 0;
    }

    private static String str(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }
}
