package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * One row per partner device registered for push notifications (new-order
 * alerts, prep-checklist reminders). Unlike CustomerFcmToken there's no
 * natural key like a mobile number — the owner, kitchen staff, and any
 * future partner device all register independently, so the token itself is
 * the key. Replaces the old single-string MenuConfig.partnerFcmToken column,
 * which could only ever persist one device across a backend restart.
 */
@Data
@Entity
@Table(name = "partner_fcm_tokens")
public class PartnerFcmToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "fcm_token", nullable = false, unique = true, length = 512)
    private String fcmToken;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** This device gets the owner's "a setting was changed" alerts (switch in Hub → Reach). */
    @Column(name = "owner_alerts")
    private Boolean ownerAlerts;
}
