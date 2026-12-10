package com.swadmahal.repository;

import com.swadmahal.model.GuestPushDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Optional;

@Repository
public interface GuestPushDeviceRepository extends JpaRepository<GuestPushDevice, Long> {
    Optional<GuestPushDevice> findByVisitorId(String visitorId);

    @Transactional
    void deleteByFcmToken(String fcmToken);

    @Transactional
    void deleteByFcmTokenIn(Collection<String> fcmTokens);
}
