package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "customers")
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "phone", length = 15, nullable = false, unique = true)
    private String phone;

    @Column(name = "name", length = 100)
    private String name;

    @Column(name = "email", length = 150)
    private String email;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** This customer's own invite code, shared with friends (made on first use). */
    @Column(name = "referral_code", length = 12, unique = true)
    private String referralCode;

    /** Phone of the customer whose code this customer entered, if any. */
    @Column(name = "referred_by", length = 15)
    private String referredBy;

    @Column(name = "referred_at")
    private LocalDateTime referredAt;

    /** Install id the code was entered from — one device can't be referred twice. */
    @Column(name = "referral_device_id", length = 64)
    private String referralDeviceId;
}
