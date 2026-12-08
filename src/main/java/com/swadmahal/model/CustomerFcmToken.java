package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * One row per customer device registered for push notifications (broadcast
 * promos, order updates). Keyed by mobile number — re-registering the same
 * number updates the token in place, since a customer may reinstall or
 * switch devices.
 */
@Data
@Entity
@Table(name = "customer_fcm_tokens")
public class CustomerFcmToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "mobile_number", nullable = false, unique = true, length = 15)
    private String mobileNumber;

    @Column(name = "fcm_token", nullable = false, length = 512)
    private String fcmToken;

    /** "android" or "ios" — sent by customer app 1.0.42+, null before. */
    @Column(name = "platform", length = 10)
    private String platform;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
