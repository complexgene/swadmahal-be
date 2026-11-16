package com.swadmahal.repository;

import com.swadmahal.model.PartnerFcmToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PartnerFcmTokenRepository extends JpaRepository<PartnerFcmToken, Long> {
    Optional<PartnerFcmToken> findByFcmToken(String fcmToken);
    void deleteByFcmToken(String fcmToken);
}
