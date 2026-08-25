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

    /** Global discount applied to all items (0–100). Default 30 to match current prices. */
    @Column(name = "global_discount_percent", nullable = false)
    private Integer globalDiscountPercent = 30;

    /** 4-digit PIN used by the partner app on startup. */
    @Column(name = "partner_pin", nullable = false)
    private String partnerPin = "1234";

    /** FCM token of the partner device — persisted so it survives backend restarts. */
    @Column(name = "partner_fcm_token", length = 512)
    private String partnerFcmToken;

    /** If set and in the future, FCM order notifications are suppressed until this time. */
    @Column(name = "notifications_paused_until")
    private LocalDateTime notificationsPausedUntil;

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

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
