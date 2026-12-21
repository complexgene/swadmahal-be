package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "menu_items")
public class MenuItem {

    @Id
    @Column(name = "id", nullable = false)
    private String id;          // same string IDs already used in the app (e.g. "791615591")

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "category", nullable = false)
    private String category;

    /** Base price in rupees (no discount applied). */
    @Column(name = "base_price", nullable = false)
    private Integer basePrice;

    /**
     * Cost price in rupees — what the item costs to make/source, edited by
     * staff as market prices change. Null until set; profit can't be
     * computed for an item until a cost is entered.
     */
    @Column(name = "cost_price")
    private Integer costPrice;

    /**
     * Per-item discount percentage (0–100). Applied on top of the global discount.
     * Effective price = basePrice * (1 - itemDiscount/100) * (1 - globalDiscount/100)
     */
    @Column(name = "item_discount_percent", nullable = false)
    private Integer itemDiscountPercent = 0;

    /** Bengali phonetic name shown alongside the English name (e.g. "তন্দুরি চিকেন"). */
    @Column(name = "name_bn")
    private String nameBn;

    /** When true the item is hidden from the customer-facing menu entirely. */
    @Column(name = "active", nullable = false)
    private Boolean active = true;

    /** Toggled by the partner app without touching base_price. */
    @Column(name = "out_of_stock", nullable = false)
    private Boolean outOfStock = false;

    /** URL of the dish photo (Zomato CDN or any public URL). */
    @Column(name = "image")
    private String image;

    /** Minutes needed to prepare this item. Default 10. */
    @Column(name = "prep_time_minutes", nullable = false)
    private Integer prepTimeMinutes = 10;

    /** true = veg, false = non-veg, null = not yet classified. */
    @Column(name = "is_veg")
    private Boolean isVeg;

    /**
     * Price on the online menu (customer app). Null = same as basePrice.
     * basePrice is the dine-in price (QR menu, counter/partner billing).
     */
    @Column(name = "online_price")
    private Integer onlinePrice;

    /** Shown on the online menu (customer app). */
    @Column(name = "available_online", nullable = false, columnDefinition = "BIT(1) DEFAULT 1")
    private Boolean availableOnline = true;

    /** Shown on the dine-in menu (QR menu, counter/partner billing). */
    @Column(name = "available_dine_in", nullable = false, columnDefinition = "BIT(1) DEFAULT 1")
    private Boolean availableDineIn = true;

    /** Packing charge per unit (₹), added to ONLINE (delivery) orders only. 0 = none. */
    @Column(name = "packing_charge", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer packingCharge = 0;

    /** Which outlet (brand) sells this item — see OutletBrandService. null = "swadmahal". */
    @Column(name = "outlet_id", length = 32)
    private String outletId;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
