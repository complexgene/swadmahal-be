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
 * the delivery cost the restaurant absorbs, what an online order must still
 * make depends on who is ordering ({@link Stage}):
 *
 *   first app order   may lose up to ₹40 (winning a customer costs less than
 *                     one Zomato commission)
 *   2nd–3rd order     break even (₹0)
 *   regulars          keep at least 15% of the food price — what the same
 *                     order leaves after Zomato's commission, its average
 *                     discount and the food cost (21–27 Dec 2026 report)
 *
 * All of it is set in the partner app (Offers → Limits & budget).
 *
 *   profit = Σ (price paid − item cost) × qty − discount − (rider pay − delivery charge paid)
 *
 * Item cost = the cost price set in the partner app; when there is none,
 * {@code makingCostPct} (40%) of the item's dine-in price — the usual
 * making cost of a dish.
 *
 * The discount (incl. waived delivery) is also capped at {@code maxDiscountPct}
 * (40%) of the food's selling price less the delivery cost:
 *
 *   max discount = min(margin − delivery cost − minProfit, 40% × food − delivery cost)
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
    public static final int DEFAULT_MAKING_COST_PCT = 40;
    public static final int DEFAULT_MAX_DISCOUNT_PCT = 40;
    public static final int DEFAULT_FEE_MIN_PROFIT = 10;

    private final JdbcTemplate jdbc;
    private final DeliveryChargeService delivery;

    public static final int DEFAULT_FIRST_FLOOR = -40;
    public static final int DEFAULT_GROWING_FLOOR = 0;
    public static final int DEFAULT_GROWING_UP_TO = 3;
    public static final int DEFAULT_REGULAR_KEEP_PCT = 15;
    public static final int DEFAULT_FIRST_MAX_DISCOUNT_PCT = 50;

    /** Who is ordering, by their online orders before this one. */
    public enum Stage {
        /** No online order yet. */
        FIRST,
        /** 2nd up to the growingUpTo-th order. */
        GROWING,
        /** Everyone after that — and anyone we can't identify (the strictest floor). */
        REGULAR
    }

    /**
     * firstFloor: ₹ a first order must make (negative = may lose that much).
     * growingFloor: ₹ the 2nd…growingUpTo-th order must make.
     * regularKeepPct: regulars keep at least this % of the food price.
     * firstMaxDiscountPct: the biggest discount on a first order, % of the food (others: maxDiscountPct).
     * firstNoFee: no long-distance fee on a first order.
     */
    public record Policy(int firstFloor, int growingFloor, int growingUpTo, int regularKeepPct,
                         int firstMaxDiscountPct, boolean firstNoFee) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("firstFloor", firstFloor);
            m.put("growingFloor", growingFloor);
            m.put("growingUpTo", growingUpTo);
            m.put("regularKeepPct", regularKeepPct);
            m.put("firstMaxDiscountPct", firstMaxDiscountPct);
            m.put("firstNoFee", firstNoFee);
            return m;
        }
    }

    /** One cart line: item, quantity and the unit price the customer pays. */
    public record Line(String productId, int quantity, double unitPrice) {}

    /**
     * minProfit: what an order must still make after a discount (₹30).
     * makingCostPct: an item's cost when no cost price is set, as % of its dine-in price (40%).
     * feeMinProfit: an order that can't make this even at full price (small basket, far away)
     *   gets a long-distance fee that brings it up to this (₹10).
     * maxDiscountPct: the discount never goes above this % of the food's price, less the delivery cost (40%).
     */
    public record Settings(int minProfit, int makingCostPct, int feeMinProfit, int maxDiscountPct) {
        public Map<String, Object> toMap() {
            return Map.of("minProfit", minProfit, "makingCostPct", makingCostPct, "feeMinProfit", feeMinProfit,
                    "maxDiscountPct", maxDiscountPct);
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
    private volatile Policy policyCache;
    private volatile long policyAt;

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
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS making_cost_pct INT NOT NULL DEFAULT "
                    + DEFAULT_MAKING_COST_PCT);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS max_discount_pct INT NOT NULL DEFAULT "
                    + DEFAULT_MAX_DISCOUNT_PCT);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS first_floor INT NOT NULL DEFAULT "
                    + DEFAULT_FIRST_FLOOR);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS growing_floor INT NOT NULL DEFAULT "
                    + DEFAULT_GROWING_FLOOR);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS growing_up_to INT NOT NULL DEFAULT "
                    + DEFAULT_GROWING_UP_TO);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS regular_keep_pct INT NOT NULL DEFAULT "
                    + DEFAULT_REGULAR_KEEP_PCT);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS first_max_discount_pct INT NOT NULL DEFAULT "
                    + DEFAULT_FIRST_MAX_DISCOUNT_PCT);
            jdbc.execute("ALTER TABLE profit_floor_config ADD COLUMN IF NOT EXISTS first_no_fee BOOLEAN NOT NULL DEFAULT TRUE");
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS profit_floor_outlets (
                      outlet_id VARCHAR(32) PRIMARY KEY,
                      cost_like VARCHAR(32) NULL
                    ) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci""");
        } catch (Exception e) {
            log.warn("[ProfitFloor] could not create its table: {}", e.toString());
        }
    }

    // ── settings ────────────────────────────────────────────────────────

    public Settings settings() {
        Settings s = settingsCache;
        if (s != null && System.currentTimeMillis() - settingsAt < 60_000L) return s;
        try {
            s = jdbc.queryForObject("SELECT min_profit, making_cost_pct, fee_min_profit, max_discount_pct FROM profit_floor_config WHERE id = 1",
                    (rs, i) -> new Settings(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
        } catch (Exception e) {
            s = new Settings(DEFAULT_MIN_PROFIT, DEFAULT_MAKING_COST_PCT, DEFAULT_FEE_MIN_PROFIT, DEFAULT_MAX_DISCOUNT_PCT);
        }
        settingsCache = s;
        settingsAt = System.currentTimeMillis();
        return s;
    }

    public Settings updateSettings(Integer minProfit, Integer makingCostPct, Integer feeMinProfit, Integer maxDiscountPct) {
        if (maxDiscountPct != null) {
            if (maxDiscountPct < 0 || maxDiscountPct > 80) throw new IllegalArgumentException("Biggest discount: 0–80% of the price");
            jdbc.update("UPDATE profit_floor_config SET max_discount_pct = ? WHERE id = 1", maxDiscountPct);
        }
        if (feeMinProfit != null) {
            if (feeMinProfit < 0 || feeMinProfit > 200) throw new IllegalArgumentException("Profit the fee keeps: ₹0–200");
            jdbc.update("UPDATE profit_floor_config SET fee_min_profit = ? WHERE id = 1", feeMinProfit);
        }
        if (minProfit != null) {
            if (minProfit < 0 || minProfit > 500) throw new IllegalArgumentException("Minimum profit: ₹0–500");
            jdbc.update("UPDATE profit_floor_config SET min_profit = ? WHERE id = 1", minProfit);
        }
        if (makingCostPct != null) {
            if (makingCostPct < 5 || makingCostPct > 100) throw new IllegalArgumentException("Making cost: 5–100% of the dine-in price");
            jdbc.update("UPDATE profit_floor_config SET making_cost_pct = ? WHERE id = 1", makingCostPct);
            cached = null;
        }
        settingsCache = null;
        return settings();
    }

    public Policy policy() {
        Policy p = policyCache;
        if (p != null && System.currentTimeMillis() - policyAt < 60_000L) return p;
        try {
            p = jdbc.queryForObject("""
                    SELECT first_floor, growing_floor, growing_up_to, regular_keep_pct, first_max_discount_pct, first_no_fee
                    FROM profit_floor_config WHERE id = 1""",
                    (rs, i) -> new Policy(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getBoolean(6)));
        } catch (Exception e) {
            p = new Policy(DEFAULT_FIRST_FLOOR, DEFAULT_GROWING_FLOOR, DEFAULT_GROWING_UP_TO, DEFAULT_REGULAR_KEEP_PCT,
                    DEFAULT_FIRST_MAX_DISCOUNT_PCT, true);
        }
        policyCache = p;
        policyAt = System.currentTimeMillis();
        return p;
    }

    public Policy updatePolicy(Integer firstFloor, Integer growingFloor, Integer growingUpTo, Integer regularKeepPct,
                               Integer firstMaxDiscountPct, Boolean firstNoFee) {
        if (firstFloor != null) {
            if (firstFloor < -300 || firstFloor > 300) throw new IllegalArgumentException("First order: between lose ₹300 and keep ₹300");
            jdbc.update("UPDATE profit_floor_config SET first_floor = ? WHERE id = 1", firstFloor);
        }
        if (growingFloor != null) {
            if (growingFloor < -300 || growingFloor > 300) throw new IllegalArgumentException("Early orders: between lose ₹300 and keep ₹300");
            jdbc.update("UPDATE profit_floor_config SET growing_floor = ? WHERE id = 1", growingFloor);
        }
        if (growingUpTo != null) {
            if (growingUpTo < 1 || growingUpTo > 20) throw new IllegalArgumentException("Early orders: up to the 1st–20th order");
            jdbc.update("UPDATE profit_floor_config SET growing_up_to = ? WHERE id = 1", growingUpTo);
        }
        if (regularKeepPct != null) {
            if (regularKeepPct < -20 || regularKeepPct > 60) throw new IllegalArgumentException("Regulars keep: −20% to 60% of the order");
            jdbc.update("UPDATE profit_floor_config SET regular_keep_pct = ? WHERE id = 1", regularKeepPct);
        }
        if (firstMaxDiscountPct != null) {
            if (firstMaxDiscountPct < 0 || firstMaxDiscountPct > 80) throw new IllegalArgumentException("Biggest first-order discount: 0–80%");
            jdbc.update("UPDATE profit_floor_config SET first_max_discount_pct = ? WHERE id = 1", firstMaxDiscountPct);
        }
        if (firstNoFee != null) jdbc.update("UPDATE profit_floor_config SET first_no_fee = ? WHERE id = 1", firstNoFee);
        policyCache = null;
        return policy();
    }

    /**
     * Who is ordering: by their online orders that weren't cancelled (this
     * order not yet counted). Unknown phone → REGULAR, the strictest floor.
     */
    /** Non-cancelled app (ONLINE) orders this phone has placed; 0 for an unknown phone. */
    public int onlineOrders(String phone) {
        if (phone == null || phone.isBlank() || "WALK-IN".equals(phone)) return 0;
        try {
            Integer n = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM orders WHERE mobile_number = ? AND order_status <> 'CANCELLED'
                      AND COALESCE(order_type, 'ONLINE') = 'ONLINE'""", Integer.class, phone);
            return n == null ? 0 : n;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    public Stage stage(String phone) {
        if (phone == null || phone.isBlank() || "WALK-IN".equals(phone)) return Stage.REGULAR;
        try {
            Integer n = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM orders WHERE mobile_number = ? AND order_status <> 'CANCELLED'
                      AND COALESCE(order_type, 'ONLINE') = 'ONLINE'""", Integer.class, phone);
            int done = n == null ? 0 : n;
            if (done == 0) return Stage.FIRST;
            return done < policy().growingUpTo() ? Stage.GROWING : Stage.REGULAR;
        } catch (Exception e) {
            return Stage.REGULAR;
        }
    }

    /** ₹ an order of [sales] must still make for a customer at [stage] (negative = may lose). */
    public double floorFor(Stage stage, double sales) {
        Policy p = policy();
        return switch (stage) {
            case FIRST -> p.firstFloor();
            case GROWING -> p.growingFloor();
            case REGULAR -> sales * p.regularKeepPct() / 100.0;
        };
    }

    /** Biggest discount, % of the food, for [stage]. */
    public int capFor(Stage stage) {
        return stage == Stage.FIRST ? Math.max(policy().firstMaxDiscountPct(), 0) : settings().maxDiscountPct();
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

    /** ₹ of discount (incl. waived delivery) this cart can carry, for a regular customer. */
    public double allowance(List<Line> lines, Double distanceKm, double deliveryChargePaid) {
        return allowance(lines, distanceKm, deliveryChargePaid, Stage.REGULAR);
    }

    /** ₹ of discount (incl. waived delivery) this cart can carry for a customer at [stage]. */
    public double allowance(List<Line> lines, Double distanceKm, double deliveryChargePaid, Stage stage) {
        double sales = 0;
        for (Line l : lines) sales += l.unitPrice() * l.quantity();
        return limit(sales, margin(lines), deliveryGap(distanceKm, deliveryChargePaid), stage);
    }

    /** min(margin − delivery cost − the stage's floor, the stage's biggest-discount % of the food − delivery cost). */
    double limit(double sales, double margin, double gap, Stage stage) {
        return Math.min(margin - gap - floorFor(stage, sales), sales * capFor(stage) / 100.0 - gap);
    }

    /**
     * Long-distance fee: when this cart can't make feeMinProfit even at full
     * price (one plate from far away), the ₹ the customer pays on top of the
     * delivery charge so it does — rounded up to ₹5. 0 for most orders.
     */
    public int extraCharge(List<Line> lines, Double distanceKm, double deliveryChargePaid) {
        return extraCharge(lines, distanceKm, deliveryChargePaid, Stage.REGULAR);
    }

    /** As above; a first order pays no long-distance fee when the partner app says so. */
    public int extraCharge(List<Line> lines, Double distanceKm, double deliveryChargePaid, Stage stage) {
        if (lines == null || lines.isEmpty()) return 0;
        if (stage == Stage.FIRST && policy().firstNoFee()) return 0;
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
        int extra = settings().makingCostPct();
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

    /** Cost price when set, else 40% of the dine-in price; an unknown item counts as costing what it sells for. */
    static double unitCost(Item it, double price, int makingCostPct) {
        if (it == null) return price;
        if (it.cost() > 0) return it.cost();
        if (it.costShare() > 0) return price * it.costShare();
        return it.dineIn() * makingCostPct / 100.0;
    }

    // ── estimate (older app's cart preview, offer banners) ─────────────

    /** As {@link #allowance(List, Double, double)} from ₹ per outlet and the delivery charge. */
    public double estimate(double total, Map<String, Double> outletTotals, double deliveryCharge) {
        return estimate(total, outletTotals, deliveryCharge, Stage.REGULAR);
    }

    public double estimate(double total, Map<String, Double> outletTotals, double deliveryCharge, Stage stage) {
        Map<String, Double> parts = outletTotals == null || outletTotals.isEmpty()
                ? Map.of(OutletBrandService.DEFAULT_OUTLET, total) : outletTotals;
        Map<String, Double> ratio = snapshot().marginRatio();
        double m = 0, sales = 0;
        for (Map.Entry<String, Double> e : parts.entrySet()) {
            if (e.getValue() == null) continue;
            m += ratio.getOrDefault(e.getKey(), 0.0) * e.getValue();
            sales += e.getValue();
        }
        return limit(sales, m, deliveryGap(kmFromCharge(deliveryCharge), deliveryCharge), stage);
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
        int extra = settings().makingCostPct();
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
        int capPct = settings().maxDiscountPct();
        double max = limit(sales, sales - cost, gap, Stage.REGULAR);
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        if (!rows.isEmpty()) m.put("items", rows);
        m.put("foodSales", Math.round(sales));
        m.put("foodCost", Math.round(cost));
        m.put("foodMargin", Math.round(sales - cost));
        m.put("distanceKm", km);
        m.put("riderPay", Math.round(rider));
        m.put("deliveryChargePaid", Math.round(charge));
        m.put("deliveryCost", Math.round(gap));
        double regularFloor = floorFor(Stage.REGULAR, sales);
        m.put("minProfit", Math.round(regularFloor));
        m.put("maxDiscountPct", capPct);
        m.put("discountCap", (long) Math.max(0, Math.floor(sales * capPct / 100.0 - gap)));
        m.put("profitRoom", (long) Math.max(0, Math.floor(sales - cost - gap - regularFloor)));
        m.put("maxDiscount", (long) Math.max(0, Math.floor(max)));
        // The same order for each kind of customer: what it must keep, the most it can get off, what it keeps then.
        List<Map<String, Object>> byStage = new java.util.ArrayList<>();
        for (Stage st : Stage.values()) {
            double mx = Math.max(0, Math.floor(limit(sales, sales - cost, gap, st)));
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            r.put("stage", st.name());
            r.put("mustKeep", Math.round(floorFor(st, sales)));
            r.put("maxDiscount", (long) mx);
            r.put("keeps", Math.round(sales - cost - gap - mx));
            byStage.add(r);
        }
        m.put("byStage", byStage);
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
        return extra + "% of dine-in ₹" + Math.round(it.dineIn());
    }

    /** Every item on the online menu of [outlet] with its price, cost and margin per plate. */
    public List<Map<String, Object>> items(String outlet) {
        int extra = settings().makingCostPct();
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
        int extra = settings().makingCostPct();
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
        int extra = settings().makingCostPct();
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
