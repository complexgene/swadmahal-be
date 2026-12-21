package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.model.MenuItem;
import com.swadmahal.repository.MenuConfigRepository;
import com.swadmahal.repository.MenuItemRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MenuService {

    private final MenuItemRepository menuItemRepo;
    private final MenuConfigRepository menuConfigRepo;
    private final OutletBrandService outletBrands;

    // ── Seed ──────────────────────────────────────────────────────────────────

    @PostConstruct
    @Transactional
    public void seedIfEmpty() {
        if (menuItemRepo.count() == 0) {
            log.info("[Menu] Seeding {} menu items", SEED_DATA.length);
            for (Object[] row : SEED_DATA) {
                MenuItem m = new MenuItem();
                m.setId((String) row[0]);
                m.setName((String) row[1]);
                m.setCategory((String) row[2]);
                m.setBasePrice((Integer) row[3]);
                m.setItemDiscountPercent(0);
                m.setActive(true);
                m.setOutOfStock(false);
                menuItemRepo.save(m);
            }
            log.info("[Menu] Seed complete");
        } else {
            // Apply price/name updates to existing items from SEED_DATA
            applyUpdates();
        }
        // Ensure config row exists with 30% global discount
        if (menuConfigRepo.count() == 0) {
            MenuConfig cfg = new MenuConfig();
            cfg.setGlobalDiscountPercent(30);
            menuConfigRepo.save(cfg);
            log.info("[Menu] Default global discount set to 30%");
        }
    }

    /**
     * Inserts any SEED_DATA rows missing from the DB (e.g. new menu items added
     * in code). Deliberately does NOT touch name/price on items that already
     * exist — those are live admin-editable fields (PATCH /menu/items/{id}),
     * and this used to silently overwrite every admin rename/re-price back to
     * the hardcoded seed value on every single deploy.
     */
    @Transactional
    public void applyUpdates() {
        for (Object[] row : SEED_DATA) {
            String id = (String) row[0];
            if (menuItemRepo.existsById(id)) continue;
            MenuItem m = new MenuItem();
            m.setId(id);
            m.setName((String) row[1]);
            m.setCategory((String) row[2]);
            m.setBasePrice((Integer) row[3]);
            m.setItemDiscountPercent(0);
            m.setActive(true);
            m.setOutOfStock(false);
            menuItemRepo.save(m);
            log.info("[Menu] New item inserted: {} {}", id, row[1]);
        }
    }

    // ── Config ────────────────────────────────────────────────────────────────

    public MenuConfig getConfig() {
        return menuConfigRepo.findById(1).orElseGet(() -> {
            MenuConfig cfg = new MenuConfig();
            menuConfigRepo.save(cfg);
            return cfg;
        });
    }

    @Transactional
    public MenuConfig setGlobalDiscount(int percent, boolean online) {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("Discount must be 0–100");
        MenuConfig cfg = getConfig();
        if (online) cfg.setOnlineGlobalDiscountPercent(percent);
        else cfg.setGlobalDiscountPercent(percent);
        return menuConfigRepo.save(cfg);
    }

    @Transactional
    public MenuConfig setGlobalMarkup(int percent, boolean online) {
        if (percent < 0 || percent > 500) throw new IllegalArgumentException("Markup must be 0–500");
        MenuConfig cfg = getConfig();
        if (online) cfg.setOnlineGlobalMarkupPercent(percent);
        else cfg.setGlobalMarkupPercent(percent);
        return menuConfigRepo.save(cfg);
    }

    @Transactional
    public MenuConfig setFirstOrderDiscount(boolean enabled, int percent, int capRupees) {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("Discount must be 0–100");
        if (capRupees < 0) throw new IllegalArgumentException("Cap must be >= 0");
        MenuConfig cfg = getConfig();
        cfg.setFirstOrderDiscountEnabled(enabled);
        cfg.setFirstOrderDiscountPercent(percent);
        cfg.setFirstOrderDiscountCapRupees(capRupees);
        return menuConfigRepo.save(cfg);
    }

    @Transactional
    public MenuConfig setAnnouncement(boolean enabled, String text) {
        if (text != null && text.length() > 512) throw new IllegalArgumentException("Text too long (max 512 chars)");
        MenuConfig cfg = getConfig();
        cfg.setAnnouncementEnabled(enabled);
        cfg.setAnnouncementText(text);
        return menuConfigRepo.save(cfg);
    }

    // ── Items ─────────────────────────────────────────────────────────────────

    /**
     * Public menu for one channel. Online (customer app) and dine-in (QR menu,
     * counter/partner billing) can list different items at different prices:
     * online uses onlinePrice when set, dine-in always uses basePrice.
     */
    public List<Map<String, Object>> getMenuForCustomer(boolean online) {
        MenuConfig cfg = getConfig();
        Set<String> live = outletBrands.activeIds();
        return menuItemRepo.findByActiveTrueOrderByCategoryAscNameAsc()
                .stream()
                .filter(m -> availableOn(m, online))
                .filter(m -> live.contains(outletOf(m)))  // hidden outlets stay off the customer menu
                .map(m -> toResponse(m, cfg, online, false))
                .collect(Collectors.toList());
    }

    /**
     * Partner-only — every active item on either menu, priced for dine-in
     * (the partner bills dine-in), plus costPrice and the online-menu fields
     * so both menus can be managed from one list.
     */
    public List<Map<String, Object>> getMenuForPartner() {
        MenuConfig cfg = getConfig();
        return menuItemRepo.findByActiveTrueOrderByCategoryAscNameAsc()
                .stream()
                .map(m -> toResponse(m, cfg, false, true))
                .collect(Collectors.toList());
    }

    public List<String> getOutOfStockIds() {
        return menuItemRepo.findByActiveTrueOrderByCategoryAscNameAsc()
                .stream()
                .filter(MenuItem::getOutOfStock)
                .map(MenuItem::getId)
                .collect(Collectors.toList());
    }

    @Transactional
    public MenuItem setOutOfStock(String id, boolean oos) {
        int rows = menuItemRepo.setOutOfStock(id, oos);
        if (rows == 0) throw new IllegalArgumentException("Menu item not found: " + id);
        log.info("[Menu] Item {} out-of-stock={}", id, oos);
        return menuItemRepo.findById(id).orElseThrow();
    }

    /**
     * Creates a brand-new menu item — there was previously no way to add one
     * at all, only edit/toggle existing items (everything on the menu came
     * from the one-time SEED_DATA seed). Generates a 10-digit numeric string
     * ID matching the existing Zomato-style ID format used by every seeded
     * item, so new items are indistinguishable from the original catalog.
     */
    @Transactional
    public MenuItem addItem(String name, String category, int basePrice, String nameBn, Boolean isVeg) {
        return addItem(null, name, category, basePrice, nameBn, isVeg, null, null, null, null);
    }

    /**
     * Full form, used for catalogue imports: [id] keeps the source catalogue's
     * ID (e.g. the Zomato variant ID) when given, otherwise one is generated.
     */
    @Transactional
    public MenuItem addItem(String requestedId, String name, String category, int basePrice, String nameBn, Boolean isVeg,
                            String image, Integer onlinePrice, Boolean availableOnline, Boolean availableDineIn) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name must not be blank");
        if (category == null || category.isBlank()) throw new IllegalArgumentException("category must not be blank");
        if (basePrice < 0) throw new IllegalArgumentException("basePrice must be >= 0");

        if (onlinePrice != null && onlinePrice < 0) throw new IllegalArgumentException("onlinePrice must be >= 0");

        String id = requestedId;
        if (id != null && menuItemRepo.existsById(id)) throw new IllegalArgumentException("Menu item already exists: " + id);
        while (id == null || id.isBlank()) {
            String candidate = String.valueOf(1_000_000_000L + (long) (Math.random() * 99_999_999L));
            if (!menuItemRepo.existsById(candidate)) id = candidate;
        }

        MenuItem m = new MenuItem();
        m.setId(id);
        m.setName(name);
        m.setCategory(category);
        m.setBasePrice(basePrice);
        m.setItemDiscountPercent(0);
        m.setActive(true);
        m.setOutOfStock(false);
        m.setNameBn(nameBn);
        m.setIsVeg(isVeg);
        m.setImage(image);
        m.setOnlinePrice(onlinePrice);
        m.setAvailableOnline(availableOnline == null || availableOnline);
        m.setAvailableDineIn(availableDineIn == null || availableDineIn);
        MenuItem saved = menuItemRepo.save(m);
        log.info("[Menu] New item added via API: {} {} ({})", id, name, category);
        return saved;
    }

    @Transactional
    public MenuItem updateItem(String id, String name, Integer basePrice, Integer costPrice, Integer itemDiscountPercent, Boolean active, String nameBn, String image, Integer prepTimeMinutes, Boolean isVeg) {
        MenuItem m = menuItemRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Menu item not found: " + id));
        if (name != null) {
            if (name.isBlank()) throw new IllegalArgumentException("name must not be blank");
            m.setName(name);
        }
        if (basePrice != null) m.setBasePrice(basePrice);
        if (costPrice != null) {
            if (costPrice < 0) throw new IllegalArgumentException("costPrice must be >= 0");
            m.setCostPrice(costPrice);
        }
        if (itemDiscountPercent != null) {
            if (itemDiscountPercent < 0 || itemDiscountPercent > 100)
                throw new IllegalArgumentException("itemDiscountPercent must be 0–100");
            m.setItemDiscountPercent(itemDiscountPercent);
        }
        if (active != null) m.setActive(active);
        if (nameBn != null) m.setNameBn(nameBn);
        if (image != null) m.setImage(image);
        if (prepTimeMinutes != null) m.setPrepTimeMinutes(prepTimeMinutes);
        if (isVeg != null) m.setIsVeg(isVeg);
        return menuItemRepo.save(m);
    }

    /**
     * Online/dine-in menu settings for one item. [clearOnlinePrice] resets the
     * online price to "same as dine-in"; otherwise a null argument leaves that
     * field unchanged.
     */
    @Transactional
    public MenuItem updateChannels(String id, Integer onlinePrice, boolean clearOnlinePrice,
                                   Boolean availableOnline, Boolean availableDineIn) {
        MenuItem m = menuItemRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Menu item not found: " + id));
        if (clearOnlinePrice) {
            m.setOnlinePrice(null);
        } else if (onlinePrice != null) {
            if (onlinePrice < 0) throw new IllegalArgumentException("onlinePrice must be >= 0");
            m.setOnlinePrice(onlinePrice);
        }
        if (availableOnline != null) m.setAvailableOnline(availableOnline);
        if (availableDineIn != null) m.setAvailableDineIn(availableDineIn);
        return menuItemRepo.save(m);
    }

    // ── Price validation (called by OrderService) ─────────────────────────────

    /**
     * Returns the correct effective price for an item on the given menu.
     * Returns null if the item doesn't exist (let OrderService decide whether to reject).
     */
    public Integer effectivePrice(String itemId, boolean online) {
        return menuItemRepo.findById(itemId).map(m -> {
            MenuConfig cfg = getConfig();
            return computePrice(priceFor(m, online), m.getItemDiscountPercent(),
                    discountFor(cfg, online), markupFor(cfg, online));
        }).orElse(null);
    }

    /** Name of the item if it exists but isn't on the given menu, else null. */
    public String unavailableItemName(String itemId, boolean online) {
        return menuItemRepo.findById(itemId)
                .filter(m -> !availableOn(m, online))
                .map(MenuItem::getName)
                .orElse(null);
    }

    /** Price before any discount (after markup) on the given menu — the "MRP" shown struck through. */
    public Integer priceBeforeDiscount(String itemId, boolean online) {
        return menuItemRepo.findById(itemId)
                .map(m -> applyMarkup(priceFor(m, online), markupFor(getConfig(), online)))
                .orElse(null);
    }

    /** Packing charge per unit for online orders (0 if none / unknown item). */
    static String outletOf(MenuItem m) {
        return m.getOutletId() == null || m.getOutletId().isBlank()
                ? OutletBrandService.DEFAULT_OUTLET : m.getOutletId();
    }

    /** Outlet of a menu item, for snapshotting onto order items. */
    public String outletOf(String itemId) {
        return menuItemRepo.findById(itemId).map(MenuService::outletOf).orElse(OutletBrandService.DEFAULT_OUTLET);
    }

    @Transactional
    public MenuItem setOutlet(String itemId, String outletId) {
        if (!outletBrands.exists(outletId)) throw new IllegalArgumentException("Unknown outlet: " + outletId);
        MenuItem m = menuItemRepo.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Menu item not found: " + itemId));
        m.setOutletId(OutletBrandService.DEFAULT_OUTLET.equals(outletId) ? null : outletId);
        return menuItemRepo.save(m);
    }

    public int packingCharge(String itemId) {
        return menuItemRepo.findById(itemId).map(MenuItem::getPackingCharge).filter(p -> p != null && p > 0).orElse(0);
    }

    @org.springframework.transaction.annotation.Transactional
    public MenuConfig setOnlinePayment(boolean enabled) {
        MenuConfig cfg = getConfig();
        cfg.setOnlinePaymentEnabled(enabled);
        return menuConfigRepo.save(cfg);
    }

    /** Per-order packaging charge and platform fee for online orders (₹, ≥ 0). */
    @org.springframework.transaction.annotation.Transactional
    public MenuConfig setOrderFees(Integer packagingChargePerOrder, Integer platformFee) {
        MenuConfig cfg = getConfig();
        if (packagingChargePerOrder != null) {
            if (packagingChargePerOrder < 0 || packagingChargePerOrder > 500) throw new IllegalArgumentException("Packaging charge must be ₹0–500");
            cfg.setPackagingChargePerOrder(packagingChargePerOrder);
        }
        if (platformFee != null) {
            if (platformFee < 0 || platformFee > 500) throw new IllegalArgumentException("Platform fee must be ₹0–500");
            cfg.setPlatformFee(platformFee);
        }
        return menuConfigRepo.save(cfg);
    }

    public MenuItem updatePackingCharge(String id, int packingCharge) {
        if (packingCharge < 0) throw new IllegalArgumentException("packingCharge must be >= 0");
        MenuItem m = menuItemRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Menu item not found: " + id));
        m.setPackingCharge(packingCharge);
        return menuItemRepo.save(m);
    }

    /** Returns the item's cost price, or null if the item doesn't exist or has none set. */
    public Integer costPrice(String itemId) {
        return menuItemRepo.findById(itemId).map(MenuItem::getCostPrice).orElse(null);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static boolean availableOn(MenuItem m, boolean online) {
        return online ? !Boolean.FALSE.equals(m.getAvailableOnline()) : !Boolean.FALSE.equals(m.getAvailableDineIn());
    }

    private static int priceFor(MenuItem m, boolean online) {
        return online && m.getOnlinePrice() != null ? m.getOnlinePrice() : m.getBasePrice();
    }

    /** Each menu has its own global discount and surge (markup). */
    private static int discountFor(MenuConfig cfg, boolean online) {
        Integer v = online ? cfg.getOnlineGlobalDiscountPercent() : cfg.getGlobalDiscountPercent();
        return v != null ? v : 0;
    }

    private static int markupFor(MenuConfig cfg, boolean online) {
        Integer v = online ? cfg.getOnlineGlobalMarkupPercent() : cfg.getGlobalMarkupPercent();
        return v != null ? v : 0;
    }

    private Map<String, Object> toResponse(MenuItem m, MenuConfig cfg, boolean online, boolean includeCost) {
        int global = discountFor(cfg, online);
        int markup = markupFor(cfg, online);
        int base = priceFor(m, online);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", m.getId());
        r.put("name", m.getName());
        r.put("nameBn", m.getNameBn());
        r.put("category", m.getCategory());
        r.put("outlet", outletOf(m));
        r.put("basePrice", base);
        r.put("itemDiscountPercent", m.getItemDiscountPercent());
        r.put("globalDiscountPercent", global);
        r.put("globalMarkupPercent", markup);
        // Struck-through "was" price shown in the app — basePrice after markup,
        // BEFORE any discount. Without this the app had no honest way to show
        // the markup: it was defaulting to raw basePrice as the strikethrough,
        // which silently hid the markup inside what looked like a bigger
        // discount than actually applied.
        r.put("priceBeforeDiscount", applyMarkup(base, markup));
        r.put("price", computePrice(base, m.getItemDiscountPercent(), global, markup));
        r.put("isVeg", m.getIsVeg());
        r.put("outOfStock", m.getOutOfStock());
        r.put("active", m.getActive());
        r.put("image", m.getImage());
        r.put("prepTimeMinutes", m.getPrepTimeMinutes());
        // Packing applies to online orders only.
        r.put("packingCharge", online && m.getPackingCharge() != null ? m.getPackingCharge() : 0);
        // costPrice is deliberately never included in the customer-facing
        // response — only the partner endpoint sets includeCost=true.
        if (includeCost) {
            r.put("costPrice", m.getCostPrice());
            r.put("onlinePrice", m.getOnlinePrice());
            r.put("onlineEffectivePrice", computePrice(priceFor(m, true), m.getItemDiscountPercent(),
                    discountFor(cfg, true), markupFor(cfg, true)));
            r.put("availableOnline", availableOn(m, true));
            r.put("availableDineIn", availableOn(m, false));
            r.put("onlinePackingCharge", m.getPackingCharge() != null ? m.getPackingCharge() : 0);
        }
        return r;
    }

    private int applyMarkup(int base, int markup) {
        return (int) Math.round(base * (1.0 + markup / 100.0));
    }

    /** effective price = basePrice * (1 + markup/100) * (1 - itemDiscount/100) * (1 - globalDiscount/100) */
    private int computePrice(int base, int itemDiscount, int globalDiscount, int markup) {
        double after = base * (1.0 + markup / 100.0) * (1.0 - itemDiscount / 100.0) * (1.0 - globalDiscount / 100.0);
        return (int) Math.round(after);
    }

    // ── Seed data (current_price direct from SBZMenu.xlsx, no discount) ──────────
    private static final Object[][] SEED_DATA = {
        {"1065613818","Tandoori Chicken [Half]","Starters",299},
        {"1056236637","Chicken Tikka Kebab [6 Pc]","Starters",150},
        {"1056236681","Paneer Tikka Kebab [6 Pc]","Starters",180},
        {"1056236682","Chicken Reshmi Kebab [6 Pc]","Starters",170},
        {"1071030585","Chicken Tikka Butter Masala","Starters",199},
        {"1049773547","Soybean Chilli","Starters",130},
        {"1072072435","Crispy Soybean","Starters",130},
        {"1049905718","Chilli Paneer Half [4 Pc]","Starters",100},
        {"1049905719","Chilli Paneer Full [8 Pc]","Starters",170},
        {"1030082767","Paneer Satay","Starters",70},
        {"1072072493","Paneer Sweet and Sour","Starters",170},
        {"1038145528","Hara Bhara Kebab [6 Pieces]","Starters",130},
        {"1047229234","Gobhi Manchurian Dry","Starters",130},
        {"1072071478","Cheese Balls [6 Pieces]","Starters",170},
        {"1072071506","Aloo Tikki [6 Pieces]","Starters",130},
        {"1028241110","Chilli Chicken Dry [6 Pieces]","Starters",150},
        {"1019566292","Chicken Satay","Starters",40},
        {"1019566293","Chicken Lollipop Dry","Starters",40},
        {"1072071150","Crispy Chicken (Half)","Starters",100},
        {"1072071151","Crispy Chicken (Full)","Starters",150},
        {"1028644740","Special Chicken Lollipop Dry [2 Pieces]","Starters",80},
        {"1028645447","Special Chicken Satay [2 Pieces]","Starters",80},
        {"1040804287","Garlic Prawns Dry","Starters",199},
        {"1072072508","Garlic Chicken Dry","Starters",170},
        {"1072072528","Mongolian Chicken","Starters",170},
        {"1072072535","Ginger Chicken","Starters",170},
        {"1072072545","Lemon Chicken Dry","Starters",170},
        {"1072072659","Black Pepper Chicken","Starters",170},
        {"1056398394","Chicken Drumstick Fry [1 Piece]","Starters",99},
        {"1056398395","Chicken Drumstick Fry [2 Pieces]","Starters",159},
        {"1045405139","Peri Peri Chicken Wings [4 Pieces]","Starters",149},
        {"1046043146","Crispy Fried Chicken Wings","Starters",149},
        {"1046044420","SBZ Special BBQ Chicken Wings [4 Pieces]","Starters",149},
        {"1050091912","Grilled Chicken","Starters",199},
        {"1050090953","Chicken Full Leg Fry","Starters",129},
        {"1045194003","Poha","Breakfast/Snacks",80},
        {"1045194004","Bread Toast","Breakfast/Snacks",80},
        {"1069111371","4 Pc","Breakfast/Snacks",149},
        {"1045162895","Bread Omelette","Breakfast/Snacks",59},
        {"1045194007","2 Egg","Breakfast/Snacks",49},
        {"1045194009","2 Eggs","Breakfast/Snacks",40},
        {"1019566306","Aloo Biryani","Biryani",70},
        {"1026690744","Biryani with 1 Egg [No Chicken]","Biryani",80},
        {"1026818769","Special Chicken Egg Biryani [Raita, 1 Chicken]","Biryani",140},
        {"1027723723","SBZ Special Biryani [Raita, 2 Chicken]","Biryani",180},
        {"1031086824","Chicken Egg Biryani [1 Egg]","Biryani",120},
        {"1030151996","Aloo Biryani with Chicken chaap","Biryani",160},
        {"1040309161","Egg Biryani [1 Egg] with Chicken Kasha [2 Pieces]","Biryani",130},
        {"1030152149","Aloo Biryani with Chicken Kasha [2 Pieces]","Biryani",120},
        {"1056238382","Egg Biryani With Chicken Chaap","Biryani",170},
        {"1045405142","SBZ Veggie Corn Pizza Small [6 inches]","Pizza and Pasta",149},
        {"1046045075","SBZ Peri Peri Pizza [Small, 6 inch]","Pizza and Pasta",149},
        {"1046045108","SBZ Peri Peri Paneer Pizza[Small, 6 inch]","Pizza and Pasta",182},
        {"1046045218","SBZ Peri Peri Chicken Pizza [Small, 6inch]","Pizza and Pasta",172},
        {"1046045254","SBZ Margherita Pizza [Small, 6 inch]","Pizza and Pasta",149},
        {"1046045550","SBZ Special Veg Pizza [Small, 6 inches]","Pizza and Pasta",139},
        {"1046046087","SBZ Special Chicken Pizza [Small, 6 inches]","Pizza and Pasta",159},
        {"1046047262","SBZ Cheese Corn Pizza [Small, 6inches]","Pizza and Pasta",149},
        {"1046048120","SBZ Chicken Cheese Corn Pizza [Small, 6inches]","Pizza and Pasta",179},
        {"1049780711","Cheese Onion Pizza [Small, 6inch]","Pizza and Pasta",149},
        {"1049780723","Golden Corn Cheese Pizza [6 inch]","Pizza and Pasta",149},
        {"1049780832","Onion Tomato Capsicum Cheese Pizza [6 inch]","Pizza and Pasta",139},
        {"1049780877","Veg Mushroom Cheese Pizza [6 inch]","Pizza and Pasta",169},
        {"1040584844","SBZ White Sauce Pasta","Pizza and Pasta",99},
        {"1042684689","SBZ Non Veg White Sauce Pasta","Pizza and Pasta",150},
        {"1048030410","SBZ Red Sauce Pasta","Pizza and Pasta",140},
        {"1048113961","SBZ Mix Sauce Pasta","Pizza and Pasta",160},
        {"1050113109","Single Patty","Burgers",80},
        {"1050113110","Double Patty","Burgers",99},
        {"1050113230","Single Patty","Burgers",99},
        {"1050113231","Double Patty","Burgers",130},
        {"1056237248","Veg Momos (6 pcs)","Momos",60},
        {"1056237249","Veg Momos (8 pcs)","Momos",80},
        {"1039294450","Gondhoraj Chicken Momos [6 Pieces]","Momos",80},
        {"1025321491","Fried Chicken Momos [6 Pieces]","Momos",80},
        {"1049785876","Kurkurey Chicken Momos [6 Pc]","Momos",100},
        {"1019566318","Chicken Momos [6 Pieces]","Momos",70},
        {"1027090447","Chicken Momos [8 Pieces]","Momos",90},
        {"1056238659","Chicken Pan Fried Momos [6 Pc]","Momos",99},
        {"1068998764","Chicken Tandoori Momos [6 Pieces]","Momos",119},
        {"1068998765","Chicken Tandoori Momos [8 Pieces]","Momos",139},
        {"1047589078","Chicken Pakoda","Snacks",25},
        {"1019566289","Crispy Chicken Popcorn [10 Pieces]","Snacks",99},
        {"1047576173","Fish Finger [4 Pieces]","Snacks",99},
        {"1047576296","Full [8 Pieces]","Snacks",99},
        {"1069111372","Egg Devils and Kasundi","Snacks",40},
        {"1047569240","Fish Fry","Snacks",90},
        {"1025859800","Chicken Cutlet [1 Piece]","Snacks",70},
        {"1025869531","Paneer Pakoda [4 Pieces]","Snacks",140},
        {"1047576064","Fish Diamond Fry","Snacks",120},
        {"1047284640","French Fries","Snacks",99},
        {"1035006151","Crispy Baby Corn with Sweet and Spicy Sauce","Snacks",150},
        {"1038525104","Chicken 65 Dry","Snacks",140},
        {"1038856690","SBZ Pan Tossed Fish","Snacks",140},
        {"1042647879","Peri Peri Popcorn","Snacks",69},
        {"1037686529","Chicken Hot and Sour Soup","Soups",99},
        {"1037685218","Veg Hot and Sour Soup","Soups",79},
        {"1038857320","Veg Manchow Soup","Soups",89},
        {"1049774230","Veg Mushroom Soup","Soups",70},
        {"1049774599","Chicken Manchow Soup With Fried Noodles","Soups",99},
        {"1038855215","Paneer Manchurian","Main Course",180},
        {"1030152949","Paneer Butter Masala [500 ml]","Main Course",180},
        {"1063053343","Matar Paneer","Main Course",160},
        {"1072070560","Kadai Paneer","Main Course",170},
        {"1072070511","Paneer Do Pyaaza","Main Course",180},
        {"1045405138","Alur dum","Main Course",40},
        {"1019566300","Chicken Kosha [4 Pieces]","Main Course",120},
        {"1019566301","Chicken Drums Of Heaven [2 Piece]","Main Course",99},
        {"1025858798","Kadhai Chicken","Main Course",170},
        {"1025858799","Chicken Dopiaza","Main Course",170},
        {"1025858800","Chicken Masala","Main Course",170},
        {"1025858801","Chicken Bharta","Main Course",170},
        {"1072070699","Butter Chicken","Main Course",170},
        {"1072070918","Chicken Rezala","Main Course",170},
        {"1072070981","Afghani Chicken","Main Course",170},
        {"1072071041","Chicken Handi","Main Course",170},
        {"1025858802","Chicken Butter Masala","Main Course",159},
        {"1072070940","Chicken Reshmi Butter Masala","Main Course",189},
        {"1021917760","Chicken Chaap [1 Piece]","Main Course",79},
        {"1025869530","Chicken Chaap [2 pieces]","Main Course",149},
        {"1028241111","Chicken Manchurian [6 Pieces]","Main Course",179},
        {"1019566294","Chilli Chicken [6 Pieces]","Main Course",159},
        {"1027853518","Veg Fried Rice with Chilli Chicken [4 Pieces]","Combos",159},
        {"1030152304","Basonti Pulao with Chicken Kasha [2 Pieces]","Combos",159},
        {"1071545887","Butter Naan [2 Pcs] + Daal Makhani","Combos",129},
        {"1071547594","Butter Naan [2 Pcs] + Paneer Butter Masala","Combos",199},
        {"1030152454","Peri Peri French Fries with Masala Coke","Combos",99},
        {"1030152575","Veg Fried Rice with Chilli Paneer [4 Pieces]","Combos",189},
        {"1030152877","Fried Rice with Chicken Kasha [2 Pieces]","Combos",149},
        {"1030168428","4 Roti with Egg Tadka","Combos",89},
        {"1030168429","Roti [4 Pieces] With Chicken Kasha [2 Pieces]","Combos",89},
        {"1031030708","Paratha [2 Pieces] with Chicken Kosha [2 Pieces]","Combos",99},
        {"1031494479","Luchi [4 Pieces] with Chicken Kasha [2 Pieces]","Combos",89},
        {"1031494480","Luchi [4 Pieces] with Aloo Dum","Combos",70},
        {"1035006150","Koraisutir Kochuri[3 Pc] with Chicken Kosha [2 Pieces]","Combos",99},
        {"1025858795","Veg Pulao","Rice and Chowmein",100},
        {"1025858796","Paneer Pulao","Rice and Chowmein",130},
        {"1025858797","Basonti Pulao","Rice and Chowmein",120},
        {"1056237989","Zaffrani Pulao","Rice and Chowmein",170},
        {"1056237990","Green Peas Pulao","Rice and Chowmein",120},
        {"1072070865","Navratan Pulao","Rice and Chowmein",180},
        {"1072070874","Veg Sweet Kashmiri Pulao","Rice and Chowmein",160},
        {"1072070888","Chicken Kashmiri Pulao","Rice and Chowmein",180},
        {"1028937392","Plain Steamed Basmati Rice","Rice and Chowmein",40},
        {"1019566308","Indian Veg Fried Rice [Sweet]","Rice and Chowmein",90},
        {"1030034593","Chinese Veg Fried Rice","Rice and Chowmein",90},
        {"1030034594","Chinese Egg Fried Rice","Rice and Chowmein",100},
        {"1030034595","Chinese Chicken Fried Rice","Rice and Chowmein",110},
        {"1030034596","Chinese Egg Chicken Fried Rice","Rice and Chowmein",130},
        {"1025856278","Chinese Mixed Fried Rice","Rice and Chowmein",140},
        {"1025856279","Jeera Rice","Rice and Chowmein",80},
        {"1047433976","Veg Chowmein","Rice and Chowmein",60},
        {"1047434304","Egg Chowmein","Rice and Chowmein",70},
        {"1047433999","Chicken Chowmein","Rice and Chowmein",90},
        {"1047434160","Egg Chicken Chowmein","Rice and Chowmein",110},
        {"1049785633","Chicken Mushroom Noodles","Rice and Chowmein",130},
        {"1049791584","Egg Chicken Mushroom Noodles","Rice and Chowmein",140},
        {"1069115042","Non Veg Mixed Chowmein","Rice and Chowmein",140},
        {"1047435548","Chicken Hakka Noodles","Rice and Chowmein",90},
        {"1047435488","Veg Paneer Mixed Chowmein","Rice and Chowmein",140},
        {"1062754487","Chilli Garlic Noodles","Rice and Chowmein",110},
        {"1019566303","Roti [6 Pc]","Breads",69},
        {"1019566302","Plain Paratha","Breads",25},
        {"1019566304","Petai Paratha [100 g, Without subji]","Breads",40},
        {"1025860528","Laccha Paratha","Breads",35},
        {"1030168432","Veg Cheese Sandwich","Breads",89},
        {"1041813244","Veg Paneer Sandwich","Breads",99},
        {"1069125437","Masala Kulche","Breads",40},
        {"1069128054","Paneer Kulche","Breads",60},
        {"1056352256","Plain Naan","Breads",30},
        {"1056372333","Butter Naan","Breads",40},
        {"1056353720","Garlic Naan","Breads",40},
        {"1056353721","Cheese Garlic Naan","Breads",60},
        {"1021394218","Egg Mughlai Paratha","Breads",90},
        {"1049780993","Chicken Mughlai Paratha","Breads",120},
        {"1049781205","Egg Chicken Mughlai Paratha","Breads",130},
        {"1019566312","Veg Paneer Roll","Rolls",70},
        {"1021203403","Egg Roll","Rolls",40},
        {"1019566314","Chicken Roll","Rolls",70},
        {"1019566315","Egg Chicken Roll","Rolls",80},
        {"1028964724","Laccha Egg Roll","Rolls",50},
        {"1028964725","Laccha Chicken Roll","Rolls",80},
        {"1028964726","Laccha Egg Chicken Roll","Rolls",90},
        {"1056237074","Chicken Kebab Rolls","Rolls",130},
        {"1021816102","Masala Coke","Beverages",60},
        {"1047170968","Blue Lagoon Mojito","Beverages",80},
        {"1028949519","Fresh Lime Soda","Beverages",70},
        {"1028964727","Kancha Aam Sharbat","Beverages",70},
        {"1069084653","Kala Khatta Mocktails","Beverages",70},
        {"1047170967","Cold Coffee","Beverages",120},
        {"1030168430","Oreo Milkshake","Beverages",99},
        {"1030168431","Kitkat Shake","Beverages",99},
        {"1047159825","Chocolate Milkshake","Beverages",99},
        {"1056238377","Sprite (1 Litre)","Beverages",50},
        {"1056238378","Sprite (250 ml)","Beverages",20},
        {"1056238379","Sprite (2 Litre)","Beverages",99},
        {"1056238380","Sprite (500 ml)","Beverages",30},
        {"1028235223","Thums Up (1 Litre)","Beverages",50},
        {"1028235224","Thums Up (2 Litre)","Beverages",99},
        {"1028235225","Thums Up (250 ml)","Beverages",20},
        {"1028235226","Thums Up (500 ml)","Beverages",30},
        {"1028323839","Maaza","Beverages",15},
        {"1056237991","Erzl Beverage","Beverages",30},
        {"1056237992","Jeera Beverage","Beverages",20},
        {"1056237993","Sprite (1 Litre)","Beverages",50},
        {"1056237994","Sprite (250 ml)","Beverages",20},
        {"1056237995","Sprite (500 ml)","Beverages",30},
        {"1072074219","Fanta (1 Litre)","Beverages",50},
        {"1072074220","Fanta (250 ml)","Beverages",20},
        {"1072074221","Fanta (500 ml)","Beverages",30},
        {"1072074222","Limca (1 Litre)","Beverages",50},
        {"1072074223","Limca (250 ml)","Beverages",20},
        {"1072074224","Limca (500 ml)","Beverages",30},
        {"1050482306","Kinley Water (500 ml)","Beverages",10},
        {"1050482307","Kinley Water (1 Litre)","Beverages",20},
        {"1050482308","Kinley Water (2 Litre)","Beverages",30},
        {"1028362900","Green Salad","Salads",50},
        {"1028369801","Cucumber Salad","Salads",30},
        {"1028369802","Onion Salad","Salads",30},
        {"1047841841","Raita","Raita And Sides",30},
        {"1037686528","Veg Thali","Thali and Mini Meals",80},
        {"1031489799","Egg Thali [1 Egg]","Thali and Mini Meals",90},
        {"1031491392","Fish Thali","Thali and Mini Meals",100},
        {"1037267901","Rui Mach Curry [1 Piece]","Thali and Mini Meals",50},
        {"1037741272","Chicken Thali","Thali and Mini Meals",120},
        {"1028362621","Rabri Malai Ice Cream","Ice Creams",30},
        {"1039977820","Butterscotch Twister Cone Ice Cream","Ice Creams",30},
        {"1039976577","Kolkata Kulfi","Ice Creams",30},
        {"1039977821","Twister Chocolate Ice Cream","Ice Creams",30}
    
    };
}
