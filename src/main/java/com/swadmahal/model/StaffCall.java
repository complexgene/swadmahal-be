package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "staff_calls")
@Getter @Setter @NoArgsConstructor
public class StaffCall {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer tableNumber;

    @Column(nullable = false)
    private String message;  // "Call Staff" or custom reason

    @Column(nullable = false)
    private Boolean resolved = false;

    @CreationTimestamp
    private LocalDateTime calledAt;
}
