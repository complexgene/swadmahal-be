package com.swadmahal.repository;

import com.swadmahal.model.AuditPurchase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AuditPurchaseRepository extends JpaRepository<AuditPurchase, Long> {

    @Query("SELECT a FROM AuditPurchase a WHERE YEAR(a.entryDate) = :year AND MONTH(a.entryDate) = :month ORDER BY a.entryDate, a.createdAt")
    List<AuditPurchase> findByMonth(@Param("year") int year, @Param("month") int month);

    /** All purchases still owed, oldest first — across every month. */
    @Query("SELECT a FROM AuditPurchase a WHERE a.paid = false ORDER BY a.entryDate, a.createdAt")
    List<AuditPurchase> findDue();
}
