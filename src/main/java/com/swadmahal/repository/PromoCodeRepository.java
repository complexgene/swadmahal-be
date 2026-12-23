package com.swadmahal.repository;

import com.swadmahal.model.PromoCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PromoCodeRepository extends JpaRepository<PromoCode, Long> {
    List<PromoCode> findAllByOrderByCreatedAtDesc();
    List<PromoCode> findAllByActiveTrueOrderByCreatedAtDesc();
    Optional<PromoCode> findByCodeIgnoreCaseAndActiveTrue(String code);
    boolean existsByCodeIgnoreCase(String code);
    Optional<PromoCode> findFirstByRuleKey(String ruleKey);
}
