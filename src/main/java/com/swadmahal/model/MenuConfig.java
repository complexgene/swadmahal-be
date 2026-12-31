package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * Single-row config table that holds the global discount percentage
 * applied to every item on the customer-facing menu.
 *
 * Effective price = basePrice * (1 - itemDiscount/100) * (1 - globalDiscount/100)
 *
 * Only one row ever exists (id = 1). Upserted on first request.
 */
@Data
@Entity
@Table(name = "menu_config")
public class MenuConfig {

    @Id
    @Column(name = "id")
    private Integer id = 1;

    /** Dine-in global discount (0–100), applied to every dine-in item. Default 30 to match current prices. */
    @Column(name = "global_discount_percent", nullable = false)
    private Integer globalDiscountPercent = 30;

    /**
     * Global markup applied to every item's basePrice BEFORE the discount —
     * effective price = basePrice * (1 + markup/100) * (1 - itemDiscount/100) * (1 - globalDiscount/100).
     * Lets staff bump all menu prices at once (e.g. ingredient cost increase)
     * without editing each item individually.
     */
    @Column(name = "global_markup_percent", nullable = false)
    private Integer globalMarkupPercent = 0;

    /** Online (customer app) global discount — separate from the dine-in one above. */
    @Column(name = "online_global_discount_percent", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer onlineGlobalDiscountPercent = 0;

    /** Online surge / price increase — separate from the dine-in markup above. */
    @Column(name = "online_global_markup_percent", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer onlineGlobalMarkupPercent = 0;

    /** Customer delivery charge on/off — off makes every online delivery free. */
    @Column(name = "delivery_charge_enabled", nullable = false, columnDefinition = "BIT(1) DEFAULT 1")
    private Boolean deliveryChargeEnabled = true;

    /** Delivery is free up to this distance (straight-line km)... */
    @Column(name = "delivery_free_km", nullable = false, columnDefinition = "DOUBLE DEFAULT 3")
    private Double deliveryFreeKm = 3.0;

    /** ...then this many rupees for each started km beyond it. */
    @Column(name = "delivery_per_km_rate", nullable = false, columnDefinition = "INT DEFAULT 8")
    private Integer deliveryPerKmRate = 8;

    /** Rider payout per delivery: this base fee covers the first riderBaseKm (road km)... */
    @Column(name = "rider_base_fee", nullable = false, columnDefinition = "INT DEFAULT 30")
    private Integer riderBaseFee = 30;

    @Column(name = "rider_base_km", nullable = false, columnDefinition = "DOUBLE DEFAULT 3")
    private Double riderBaseKm = 3.0;

    /** ...then this many rupees for each started km beyond it. */
    @Column(name = "rider_per_km_rate", nullable = false, columnDefinition = "INT DEFAULT 8")
    private Integer riderPerKmRate = 8;

    /** 4-digit PIN used by the partner app on startup. */
    @Column(name = "partner_pin", nullable = false)
    private String partnerPin = "1234";

    /**
     * @deprecated unused — replaced by the partner_fcm_tokens table, which
     * supports multiple partner devices (owner + kitchen) instead of
     * overwriting a single column on every new registration. Column kept
     * (not dropped) since ddl-auto=update never removes columns anyway.
     */
    @Deprecated
    @Column(name = "partner_fcm_token", length = 512)
    private String partnerFcmToken;

    /** If set and in the future, FCM order notifications are suppressed until this time. */
    @Column(name = "notifications_paused_until")
    private LocalDateTime notificationsPausedUntil;

    /** Closing checklist (Kitchen banner + repeating push) — on unless switched off. null = on. */
    @Column(name = "closing_reminder_enabled")
    private Boolean closingReminderEnabled;

    /** IST time the closing checklist becomes due, "HH:mm". null = 22:30. */
    @Column(name = "closing_reminder_time", length = 5)
    private String closingReminderTime;

    /** Meal-time customer push nudges (lunch/snacks/dinner/late night). null = off. */
    @Column(name = "meal_nudges_enabled")
    private Boolean mealNudgesEnabled;

    /**
     * Number customers reach us on (customer app "WhatsApp us" / Help & Support),
     * 10 digits. Editable in partner Settings → Contact. null = app's built-in default.
     */
    @Column(name = "support_phone", length = 15)
    private String supportPhone;

    /**
     * Minimum partner app version that is allowed to run.
     * Format: "major.minor.patch" (e.g. "1.0.2").
     * If the running app's versionName is older than this, a force-update dialog is shown.
     */
    @Column(name = "min_partner_version", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT '1.0.0'")
    private String minPartnerVersion = "1.0.0";

    /** Google Drive folder/file URL where staff can download the latest partner APK. */
    @Column(name = "partner_apk_url", length = 512)
    private String partnerApkUrl;

    /**
     * Minimum customer app version that is allowed to run.
     * Format: "major.minor.patch" (e.g. "1.0.2").
     * If the running app's versionName is older than this, a force-update screen is shown.
     */
    @Column(name = "min_customer_version", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT '1.0.0'")
    private String minCustomerVersion = "1.0.0";

    /** Direct APK download URL for the customer app (sideloaded, not Play Store). */
    @Column(name = "customer_apk_url", length = 512)
    private String customerApkUrl;

    /**
     * iPhone equivalent of minCustomerVersion. iPhones are only gated when
     * this AND customerIosUpdateUrl are set — otherwise there's nowhere to
     * send them (e.g. while the App Store listing is still in review).
     */
    @Column(name = "min_customer_ios_version", length = 20)
    private String minCustomerIosVersion;

    /** App Store (or public TestFlight) link the iPhone update screen opens. */
    @Column(name = "customer_ios_update_url", length = 512)
    private String customerIosUpdateUrl;

    /** Last customer-app version seen live on Google Play (read from the listing; kept if Play can't be reached). */
    @Column(name = "play_store_version", length = 20)
    private String playStoreVersion;

    /** Swadmahal's business UPI QR (image URL): riders show it to customers paying at the door. */
    @Column(name = "payment_qr_url", length = 500)
    private String paymentQrUrl;

    /** Whether the first-order discount promo is currently active. */
    @Column(name = "first_order_discount_enabled", nullable = false)
    private boolean firstOrderDiscountEnabled = true;

    /** Percentage off a customer's first ONLINE (delivery) order, by mobile number. */
    @Column(name = "first_order_discount_percent", nullable = false)
    private Integer firstOrderDiscountPercent = 50;

    /** Max rupees the first-order discount can knock off a single order. */
    @Column(name = "first_order_discount_cap_rupees", nullable = false)
    private Integer firstOrderDiscountCapRupees = 50;

    /** Minimum cart value (pre-discount) required to qualify for the first-order discount. */
    @Column(name = "first_order_discount_min_order_value", nullable = false)
    private Integer firstOrderDiscountMinOrderValue = 250;

    /**
     * Scrolling announcement text shown on the customer app's home screen.
     * Editable from the Partner app (Audit → Settings) without a redeploy.
     */
    @Column(name = "announcement_text", length = 512)
    private String announcementText = "Any Problem? Call us - 9749083818";

    /** Whether the announcement bar is currently shown on the customer app. */
    @Column(name = "announcement_enabled", nullable = false)
    private boolean announcementEnabled = true;

    /** Daily opening time, IST, "HH:mm". Online orders are accepted from here... */
    @Column(name = "outlet_open_time", nullable = false, columnDefinition = "VARCHAR(5) DEFAULT '11:30'")
    private String outletOpenTime = "11:30";

    /** ...until here (IST, "HH:mm"). */
    @Column(name = "outlet_close_time", nullable = false, columnDefinition = "VARCHAR(5) DEFAULT '23:00'")
    private String outletCloseTime = "23:00";

    /**
     * AUTO = follow the daily hours above; OPEN / CLOSED = manual override
     * from the partner app (e.g. closing early for a holiday).
     */
    @Column(name = "outlet_mode", nullable = false, columnDefinition = "VARCHAR(10) DEFAULT 'AUTO'")
    private String outletMode = "AUTO";

    /** Online orders need at least this item total (₹, before promo/delivery)... */
    @Column(name = "min_order_amount", nullable = false, columnDefinition = "INT DEFAULT 200")
    private int minOrderAmount = 200;

    /** ...unless the partner app has switched the rule off. */
    @Column(name = "min_order_enabled", nullable = false, columnDefinition = "BIT(1) DEFAULT 1")
    private boolean minOrderEnabled = true;

    /** Flat packaging charge (₹) added to every ONLINE order; 0 = none. */
    @Column(name = "packaging_charge_per_order", nullable = false, columnDefinition = "INT DEFAULT 0")
    private int packagingChargePerOrder = 0;

    /** Customers can pay online (Razorpay UPI/cards) — switch in partner Settings → Payments. */
    @Column(name = "online_payment_enabled", nullable = false, columnDefinition = "BIT(1) DEFAULT 0")
    private boolean onlinePaymentEnabled = false;

    /** Flat platform fee (₹) added to every ONLINE order; 0 = none. */
    @Column(name = "platform_fee", nullable = false, columnDefinition = "INT DEFAULT 0")
    private int platformFee = 0;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
