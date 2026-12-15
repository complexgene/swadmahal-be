package com.swadmahal.repository;

import org.springframework.data.repository.query.Param;

import org.springframework.data.jpa.repository.Query;

import org.springframework.data.jpa.repository.Modifying;

import com.swadmahal.model.Feedback;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {
    List<Feedback> findByMobileNumberOrderByCreatedAtDesc(String mobileNumber);
    List<Feedback> findAllByOrderByCreatedAtDesc();
    boolean existsByOrderId(String orderId);
    Optional<Feedback> findByOrderId(String orderId);
    List<Feedback> findByOrderIdIn(Collection<String> orderIds);
    List<Feedback> findByCreatedAtBetweenOrderByCreatedAtDesc(LocalDateTime start, LocalDateTime end);

    /** Account deletion: drop personal details, keep the ratings. */
    @Modifying
    @Query("UPDATE Feedback f SET f.mobileNumber = NULL, f.customerName = NULL WHERE f.mobileNumber = :mobile")
    int anonymiseForMobile(@Param("mobile") String mobileNumber);
}
