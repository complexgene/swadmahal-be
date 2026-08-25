package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "feedback")
public class Feedback {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id")
    private String orderId;

    /** Customer mobile — optional, for ad campaigns */
    @Column(name = "mobile_number", length = 20)
    private String mobileNumber;

    @Column(name = "customer_name", length = 100)
    private String customerName;

    @Column(name = "table_number")
    private Integer tableNumber;

    /** JSON string storing per-item ratings: [{"name":"Biryani","rating":4}, ...] */
    @Column(name = "item_ratings", columnDefinition = "TEXT")
    private String itemRatings;

    /** 1–5 rating for service */
    @Column(name = "service_rating")
    private Integer serviceRating;

    /** 1–5 rating for atmosphere */
    @Column(name = "atmosphere_rating")
    private Integer atmosphereRating;

    /** Optional free-text comment */
    @Column(name = "comment", columnDefinition = "TEXT")
    private String comment;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
