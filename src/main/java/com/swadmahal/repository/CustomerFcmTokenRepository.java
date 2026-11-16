package com.swadmahal.repository;

import com.swadmahal.model.CustomerFcmToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CustomerFcmTokenRepository extends JpaRepository<CustomerFcmToken, Long> {
    Optional<CustomerFcmToken> findByMobileNumber(String mobileNumber);
}
