package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * A customer-app install registered for push before logging in (app 1.0.43+),
 * keyed by the app's anonymous visitor id. Lets offers reach people who
 * browse without an account. The row is removed once the same token is
 * registered against a phone number at login (customer_fcm_tokens).
 */
@Data
@Entity
@Table(name = "guest_push_devices")
public class GuestPushDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "visitor_id", nullable = false, unique = true, length = 64)
    private String visitorId;

    @Column(name = "fcm_token", nullable = false, length = 512)
    private String fcmToken;

    /** "android" or "ios". */
    @Column(name = "platform", length = 10)
    private String platform;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
