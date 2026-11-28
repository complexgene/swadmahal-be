package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One customer-app install reaching one step of the ordering funnel on one
 * day (Asia/Kolkata). Unique per (day, stage, visitor), so each count in the
 * partner app's Funnel tab is a number of people, not of taps. The visitor id
 * is a random id the app generates on install; the phone is filled in when the
 * customer is logged in (from their token), so staff can call people who
 * browsed but didn't order.
 */
@Data
@NoArgsConstructor
@Entity
@Table(name = "funnel_events",
        uniqueConstraints = @UniqueConstraint(name = "uk_funnel_day_stage_visitor",
                columnNames = {"day", "stage", "visitor_id"}),
        indexes = @Index(name = "idx_funnel_day", columnList = "day"))
public class FunnelEvent {

    /** In funnel order. Orders placed / delivered come from the orders table, not from here. */
    public enum Stage { APP_OPEN, MENU_BROWSE, ADD_TO_CART, CHECKOUT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "day", nullable = false)
    private LocalDate day;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, length = 20)
    private Stage stage;

    @Column(name = "visitor_id", nullable = false, length = 64)
    private String visitorId;

    @Column(name = "phone", length = 15)
    private String phone;

    @Column(name = "platform", length = 10)
    private String platform;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
