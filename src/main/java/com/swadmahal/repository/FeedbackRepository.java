package com.swadmahal.repository;

import com.swadmahal.model.Feedback;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {
    List<Feedback> findByMobileNumberOrderByCreatedAtDesc(String mobileNumber);
    List<Feedback> findAllByOrderByCreatedAtDesc();
    boolean existsByOrderId(String orderId);
    Optional<Feedback> findByOrderId(String orderId);
    List<Feedback> findByCreatedAtBetweenOrderByCreatedAtDesc(LocalDateTime start, LocalDateTime end);
}
