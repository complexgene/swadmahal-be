package com.swadmahal.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Profit floor for every promo code: after the discount, the food cost and
 * the delivery cost the restaurant absorbs, an online order must still make
 * at least {@code minProfit} rupees (₹30 by default).
 *
 *   profit = Σ (price paid − item cost) × qty − discount − (rider pay − delivery charge paid)
 *
 * Item cost = the cost price set in the partner app; when there is none, the
 * item's dine-in price less {@code uncostedMargin} (₹10) — dine-in prices
 * already carry a profit, so that's a safe stand-in for the real cost.
 *
 * At checkout the cart's items and the customer's road distance are known, so
 * the floor is exact. The cart preview of an older app only sends ₹ per
 * outlet; then each outlet's typical margin (weighted by what sells online)
 * and the distance implied by the delivery charge are used instead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfitFloor {

    public static final int DEFAULT_MIN_PROFIT = 30;
    public static final int DEFAULT_UNCOSTED_MARGIN = 10;
    public static final int DEFAULT_FEE_MIN_PROFIT = 10;

    private final JdbcTemplate jdbc;
    private final DeliveryChargeService delivery;

    /** One cart line: item, quantity and the unit price the customer pays. */
    public record Line(String productId, int quantity, double unitPrice) {}

    /**
     * minProfit: what an order must still make after a discount (₹30).
     * uncostedMargin: ₹ an item's dine-in price is above its real cost when no cost price is set (₹10).
     * feeMinProfit: an order that can't make this even at full price (small basket, far away)
     *   gets a long-distance fee that brings it up to this (₹10).
     */
    public record Settings(int minProfit, int uncostedMargin, int feeMinProfit) {
        public Map<String, Object> toMap() {
            return Map.of("minProfit", minProfit, "uncostedMargin", uncostedMargin, "feeMinProfit", feeMinProfit);
        }
    }

    /**
     * Per item: outlet, online price, dine-in price, cost price (0 = not set).
     * costShare/costLike: for an outlet that's a brand of another kitchen
     * (Yum Veg, Oye Tandoors → Swadmahal), an item without a cost price costs
     * the same share of its price as at that kitchen.
     */
    record Item(String name, String outlet, double online, double dineIn, double cost, boolean onMenu,
                double costShare, String costLike) {
        Item(String name, String outlet, double online, double dineIn, double cost, boolean onMenu) {
            this(name, outlet, online, dineIn, cost, onMenu, 0, null);
        }
    }

    record Snapshot(Map<String, Item> items, Map<String, Double> marginRatio, long at) {}

    private volatile Snapshot cached;
    private volatile Settings settingsCache;
    private volatile long settingsAt;

    @PostConstruct
    void init() {
        try {
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS profit_floor_config (
                      id INT PRIMARY KEY,
                      min_profit INT NOT NULL DEFAULT 30,
                      uncosted_margin INT NOT NULL DEFAULT 10
                    ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
            jdbc.update("INSERT IGNORE INTO profit_floor_config (id) VALUES (1)");
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS fee_min_profit INT NOT NULL DEFAULT "
                    + DEFAULT_FEE_MIN_PROFIT);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS ladder_enabled BOOLEAN NOT NULL DEFAULT TRUE");
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS profit_floor_outlets (
                      outlet_id VARCHAR(32) PRIMARY KEY,
                      cost_like VARCHAR(32) NULL
                    ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
            // Yum Veg and Oye Tandoors are brands cooked in Swadmahal's kitchen.
            jdbc.update("INSERT IGNORE INTO profit_floor_outlets VALUES ('yum-veg', 'swadmahal'), ('oye-tandoors', 'swadmahal')");
        } catch (Exception e) {
            log.warn("[ProfitFloor] could not create its table: {}", e.toString());
        }
    }

    // ── settings ────────────────────────────────────────────────────────

    public Settings settings() {
        Settings s = settingsCache;
        if (s != null && System.currentTimeMillis() - settingsAt < 60_000L) return s;
        try {
            s = jdbc.queryForObject("SELECT min_profit, uncosted_margin, fee_min_profit FROM profit_floor_config WHERE id = 1",
                    (rs, i) -> new Settings(rs.getInt(1), rs.getInt(2), rs.getInt(3)));
        } catch (Exception e) {
            s = new Settings(DEFAULT_MIN_PROFIT, DEFAULT_UNCOSTED_MARGIN, DEFAULT_FEE_MIN_PROFIT);
        }
        settingsCache = s;
        settingsAt = System.currentTimeMillis();
        return s;
    }

    public Settings updateSettings(Integer minProfit, Integer uncostedMargin, Integer feeMinProfit) {
        if (feeMinProfit != null) {
            if (feeMinProfit < 0 || feeMinProfit > 200) throw new IllegalArgumentException("Profit the fee keeps: ₹0–200");
            jdbc.update("UPDATE profit_floor_config SET fee_min_profit = ? WHERE id = 1", feeMinProfit);
        }
        if (minProfit != null) {
            if (minProfit < 0 || minProfit > 500) throw new IllegalArgumentException("Minimum profit: ₹0–500");
            jdbc.update("UPDATE profit_floor_config SET min_profit = ? WHERE id = 1", minProfit);
        }
        if (uncostedMargin != null) {
            if (uncostedMargin < 0 || uncostedMargin > 200) throw new IllegalArgumentException("Margin over dine-in: ₹0–200");
            jdbc.update("UPDATE profit_floor_config SET uncosted_margin = ? WHERE id = 1", uncostedMargin);
            cached = null;
        }
        settingsCache = null;
        return settings();
    }

    /** Outlet → the outlet whose costing it uses (brands of the same kitchen). */
    public Map<String, String> costLike() {
        Map<String, String> m = new HashMap<>();
        try {
            jdbc.query("SELECT outlet_id, cost_like FROM profit_floor_outlets WHERE cost_like IS NOT NULL",
                    rs -> { m.put(rs.getString(1), rs.getString(2)); });
        } catch (Exception ignored) {
            // table not there yet
        }
        return m;
    }

    public void setCostLike(String outletId, String like) {
        if (like != null && (like.isBlank() || like.equals(outletId))) like = null;
        jdbc.update("INSERT INTO profit_floor_outlets (outlet_id, cost_like) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE cost_like = VALUES(cost_like)", outletId, like);
        cached = null;
    }

    // ── exact (checkout, or a preview that sends the items) ────────────

    /** ₹ of discount (incl. waived delivery) this cart can carry. */
    public double allowance(List<Line> lines, Double distanceKm, double deliveryChargePaid) {
        return margin(lines) - deliveryGap(distanceKm, deliveryChargePaid) - settings().minProfit();
    }

    /**
     * Long-distance fee: when this cart can't make feeMinProfit even at full
     * price (one plate from far away), the ₹ the customer pays on top of the
     * delivery charge so it does — rounded up to ₹5. 0 for most orders.
     */
    public int extraCharge(List<Line> lines, Double distanceKm, double deliveryChargePaid) {
        if (lines == null || lines.isEmpty()) return 0;
        double profit = margin(lines) - deliveryGap(distanceKm, deliveryChargePaid);
        double short_ = settings().feeMinProfit() - profit;
        return short_ <= 0 ? 0 : (int) (Math.ceil(short_ / 5.0) * 5);
    }

    /** ₹ more food (from the cart's main outlet) that would remove a fee of [fee], rounded up to ₹10. */
    public int addToWaive(List<Line> lines, int fee) {
        if (fee <= 0) return 0;
        Snapshot s = snapshot();
        Map<String, Double> byOutlet = new HashMap<>();
        for (Line l : lines) {
            Item it = s.items().get(l.productId());
            byOutlet.merge(it != null ? it.outlet() : OutletBrandService.DEFAULT_OUTLET, l.unitPrice() * l.quantity(), Double::sum);
        }
        String main = byOutlet.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                .orElse(OutletBrandService.DEFAULT_OUTLET);
        double r = s.marginRatio().getOrDefault(main, 0.0);
        if (r <= 0.05) return 0;
        return (int) (Math.ceil(fee / r / 10.0) * 10);
    }

    /** Σ (price − cost) × qty over the cart. */
    public double margin(List<Line> lines) {
        Snapshot s = snapshot();
        int extra = settings().uncostedMargin();
        double m = 0;
        for (Line l : lines) {
            Item it = s.items().get(l.productId());
            m += (l.unitPrice() - unitCost(it, l.unitPrice(), extra)) * l.quantity();
        }
        return m;
    }

    /** Rider pay the customer's delivery charge doesn't cover (negative when it covers more). */
    public double deliveryGap(Double distanceKm, double deliveryChargePaid) {
        double rider = distanceKm != null ? delivery.riderFeeFor(distanceKm) : delivery.riderBaseFee();
        return rider - deliveryChargePaid;
    }

    /** Cost price when set, else dine-in price − ₹10; an unknown item counts as costing what it sells for. */
    static double unitCost(Item it, double price, int uncostedMargin) {
        if (it == null) return price;
        if (it.cost() > 0) return it.cost();
        if (it.costShare() > 0) return price * it.costShare();
        return Math.max(0, it.dineIn() - uncostedMargin);
    }

    // ── estimate (older app's cart preview, offer banners) ─────────────

    /** As {@link #allowance(List, Double, double)} from ₹ per outlet and the delivery charge. */
    public double estimate(double total, Map<String, Double> outletTotals, double deliveryCharge) {
        Map<String, Double> parts = outletTotals == null || outletTotals.isEmpty()
                ? Map.of(OutletBrandService.DEFAULT_OUTLET, total) : outletTotals;
        Map<String, Double> ratio = snapshot().marginRatio();
        double m = 0;
        for (Map.Entry<String, Double> e : parts.entrySet()) {
            if (e.getValue() != null) m += ratio.getOrDefault(e.getKey(), 0.0) * e.getValue();
        }
        return m - deliveryGap(kmFromCharge(deliveryCharge), deliveryCharge) - settings().minProfit();
    }

    /** Road km the delivery charge implies (null = unknown → the rider's base pay). */
    Double kmFromCharge(double charge) {
        DeliveryChargeService.Settings s = delivery.settings();
        if (!s.enabled() || s.perKmRate() <= 0 || charge <= 0) return null;
        return s.freeKm() + charge / s.perKmRate();
    }

    /** Share of the online price that's margin, per outlet (what the AI offers are sized with). */
    public Map<String, Double> marginRatio() {
        return snapshot().marginRatio();
    }

    // ── explain (partner app "Profit & discounts") ─────────────────────

    /** Step-by-step sum for one order: food, cost, delivery, minimum profit → biggest discount. */
    public Map<String, Object> breakdown(List<Line> lines, Double distanceKm, double deliveryChargePaid) {
        Snapshot s = snapshot();
        int extra = settings().uncostedMargin();
        double sales = 0, cost = 0;
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (Line l : lines) {
            Item it = s.items().get(l.productId());
            double c = unitCost(it, l.unitPrice(), extra);
            sales += l.unitPrice() * l.quantity();
            cost += c * l.quantity();
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            r.put("name", it != null ? it.name() : l.productId());
            r.put("quantity", l.quantity());
            r.put("price", l.unitPrice());
            r.put("cost", c);
            r.put("costFrom", costFrom(it, extra));
            rows.add(r);
        }
        return sum(rows, sales, cost, distanceKm, deliveryChargePaid);
    }

    /** As above from an order value at an outlet, using that outlet's typical margin. */
    public Map<String, Object> breakdown(String outlet, double orderValue, Double distanceKm, double deliveryChargePaid) {
        double ratio = snapshot().marginRatio().getOrDefault(outlet, 0.0);
        return sum(List.of(), orderValue, orderValue * (1 - ratio), distanceKm, deliveryChargePaid);
    }

    private Map<String, Object> sum(List<Map<String, Object>> rows, double sales, double cost, Double km, double charge) {
        double rider = km != null ? delivery.riderFeeFor(km) : delivery.riderBaseFee();
        double gap = rider - charge;
        int min = settings().minProfit();
        double max = sales - cost - gap - min;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        if (!rows.isEmpty()) m.put("items", rows);
        m.put("foodSales", Math.round(sales));
        m.put("foodCost", Math.round(cost));
        m.put("foodMargin", Math.round(sales - cost));
        m.put("distanceKm", km);
        m.put("riderPay", Math.round(rider));
        m.put("deliveryChargePaid", Math.round(charge));
        m.put("deliveryCost", Math.round(gap));
        m.put("minProfit", min);
        m.put("maxDiscount", (long) Math.max(0, Math.floor(max)));
        m.put("profitWithoutDiscount", Math.round(sales - cost - gap));
        double short_ = settings().feeMinProfit() - (sales - cost - gap);
        m.put("feeMinProfit", settings().feeMinProfit());
        m.put("longDistanceFee", short_ <= 0 ? 0 : (long) (Math.ceil(short_ / 5.0) * 5));
        return m;
    }

    static String costFrom(Item it, int extra) {
        if (it == null) return "unknown item";
        if (it.cost() > 0) return "cost price";
        if (it.costShare() > 0) return Math.round(it.costShare() * 100) + "% of price, like " + it.costLike();
        return "dine-in ₹" + Math.round(it.dineIn()) + " − ₹" + extra;
    }

    /** Every item on the online menu of [outlet] with its price, cost and margin per plate. */
    public List<Map<String, Object>> items(String outlet) {
        int extra = settings().uncostedMargin();
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        snapshot().items().forEach((id, it) -> {
            if (!it.onMenu() || (outlet != null && !outlet.equals(it.outlet()))) return;
            double c = unitCost(it, it.online(), extra);
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            r.put("id", id);
            r.put("name", it.name());
            r.put("outlet", it.outlet());
            r.put("onlinePrice", Math.round(it.online()));
            r.put("dineInPrice", Math.round(it.dineIn()));
            r.put("costPrice", it.cost() > 0 ? Math.round(it.cost()) : null);
            r.put("cost", Math.round(c));
            r.put("costFrom", costFrom(it, extra));
            r.put("margin", Math.round(it.online() - c));
            out.add(r);
        });
        out.sort(java.util.Comparator.comparingLong(r -> (Long) r.get("margin")));
        return out;
    }

    /** Per outlet: margin %, items on the menu, with a cost price, and selling below cost. */
    public Map<String, Map<String, Object>> outletSummary() {
        int extra = settings().uncostedMargin();
        Map<String, Map<String, Object>> out = new java.util.TreeMap<>();
        snapshot().items().values().forEach(it -> {
            if (!it.onMenu()) return;
            Map<String, Object> m = out.computeIfAbsent(it.outlet(), k -> new java.util.LinkedHashMap<>(
                    Map.of("items", 0, "withCostPrice", 0, "belowCost", 0)));
            m.merge("items", 1, (a, b) -> (Integer) a + (Integer) b);
            if (it.cost() > 0) m.merge("withCostPrice", 1, (a, b) -> (Integer) a + (Integer) b);
            if (it.online() - unitCost(it, it.online(), extra) < 0) m.merge("belowCost", 1, (a, b) -> (Integer) a + (Integer) b);
        });
        snapshot().marginRatio().forEach((k, v) -> {
            if (out.containsKey(k)) out.get(k).put("marginPct", Math.round(v * 1000) / 10.0);
        });
        return out;
    }

    // ── menu snapshot ───────────────────────────────────────────────────

    private Snapshot snapshot() {
        Snapshot s = cached;
        if (s != null && System.currentTimeMillis() - s.at() < 10 * 60_000L) return s;
        try {
            s = load();
        } catch (Exception e) {
            log.warn("[ProfitFloor] could not load the menu: {}", e.toString());
            if (s != null) return s;
            s = new Snapshot(Map.of(), Map.of(), System.currentTimeMillis() - 9 * 60_000L);
        }
        cached = s;
        return s;
    }

    private Snapshot load() {
        Map<String, Object> c = jdbc.queryForList("SELECT * FROM menu_config ORDER BY id LIMIT 1").stream()
                .findFirst().orElse(Map.of());
        double dineMarkup = num(c.get("global_markup_percent")), dineDisc = num(c.get("global_discount_percent"));
        double onMarkup = num(c.get("online_global_markup_percent")), onDisc = num(c.get("online_global_discount_percent"));
        Map<String, Double> sold = new HashMap<>();
        jdbc.query("""
                SELECT oi.product_id pid, SUM(oi.quantity) q FROM order_items oi
                JOIN orders o ON o.order_id = oi.order_id
                WHERE o.order_date >= ? AND o.order_status <> 'CANCELLED' AND COALESCE(o.order_type, 'ONLINE') = 'ONLINE'
                GROUP BY oi.product_id""",
                rs -> { sold.put(String.valueOf(rs.getString("pid")), rs.getDouble("q")); },
                LocalDateTime.now(FunnelService.IST).minusDays(60));
        int extra = settings().uncostedMargin();
        Map<String, Item> items = new HashMap<>();
        Map<String, double[]> acc = new HashMap<>();
        jdbc.query("""
                SELECT id, name, COALESCE(outlet_id, 'swadmahal') outlet, base_price, online_price,
                       COALESCE(item_discount_percent, 0) item_disc, COALESCE(cost_price, 0) cost,
                       active, available_online
                FROM menu_items""", rs -> {
            int base = rs.getInt("base_price");
            Integer onlineBase = rs.getObject("online_price") == null ? null : rs.getInt("online_price");
            int itemDisc = rs.getInt("item_disc");
            double dine = price(base, itemDisc, dineDisc, dineMarkup);
            double online = price(onlineBase != null ? onlineBase : base, itemDisc, onDisc, onMarkup);
            boolean onMenu = rs.getBoolean("active") && rs.getBoolean("available_online");
            Item it = new Item(rs.getString("name"), rs.getString("outlet"), online, dine, rs.getInt("cost"), onMenu);
            String id = rs.getString("id");
            items.put(id, it);
            if (onMenu && online > 0) {
                double w = 1.0 + sold.getOrDefault(id, 0.0); // every item a little, best-sellers a lot
                double[] a = acc.computeIfAbsent(it.outlet(), k -> new double[2]);
                a[0] += w * (online - unitCost(it, online, extra));
                a[1] += w * online;
            }
        });
        Map<String, Double> ratio = new HashMap<>();
        acc.forEach((k, a) -> ratio.put(k, a[1] > 0 ? a[0] / a[1] : 0.0));
        // Brands of another kitchen: uncosted items cost the same share of their price as there.
        Map<String, String> like = costLike();
        Map<String, String> names = new HashMap<>();
        jdbc.query("SELECT id, name FROM outlets", rs -> { names.put(rs.getString(1), rs.getString(2)); });
        like.forEach((outlet, from) -> {
            Double r = ratio.get(from);
            if (r == null || like.containsKey(from)) return;
            double share = Math.max(0.01, 1 - r);
            String fromName = names.getOrDefault(from, from);
            items.replaceAll((id, it) -> outlet.equals(it.outlet())
                    ? new Item(it.name(), it.outlet(), it.online(), it.dineIn(), it.cost(), it.onMenu(), share, fromName) : it);
            double[] a = new double[2];
            items.forEach((id, it) -> {
                if (!outlet.equals(it.outlet()) || !it.onMenu() || it.online() <= 0) return;
                double w = 1.0 + sold.getOrDefault(id, 0.0);
                a[0] += w * (it.online() - unitCost(it, it.online(), extra));
                a[1] += w * it.online();
            });
            if (a[1] > 0) ratio.put(outlet, a[0] / a[1]);
        });
        return new Snapshot(items, ratio, System.currentTimeMillis());
    }

    /** Same rounding as MenuService.computePrice. */
    static double price(int base, int itemDisc, double globalDisc, double markup) {
        return Math.round(base * (1.0 + markup / 100.0) * (1.0 - itemDisc / 100.0) * (1.0 - globalDisc / 100.0));
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }
}
