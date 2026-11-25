package com.swadmahal.repository;

import com.swadmahal.model.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findByPhone(String phone);

    Optional<Customer> findByReferralCodeIgnoreCase(String referralCode);

    boolean existsByReferralDeviceId(String referralDeviceId);

    long countByReferredBy(String referredBy);

    List<Customer> findByReferredByIsNotNull();

    @Query("SELECT c FROM Customer c WHERE c.createdAt >= :from AND c.createdAt <= :to")
    List<Customer> findByDateRange(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
