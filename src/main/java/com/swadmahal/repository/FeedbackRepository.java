package com.swadmahal.repository;

import com.swadmahal.model.Feedback;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {
    List<Feedback> findByMobileNumberOrderByCreatedAtDesc(String mobileNumber);
    List<Feedback> findAllByOrderByCreatedAtDesc();
}
