package com.swadmahal.repository;

import com.swadmahal.model.StaffLedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface StaffLedgerEntryRepository extends JpaRepository<StaffLedgerEntry, Long> {

    @Query("SELECT e FROM StaffLedgerEntry e WHERE e.staff.id = :staffId " +
           "AND YEAR(e.entryDate) = :year AND MONTH(e.entryDate) = :month " +
           "ORDER BY e.entryDate, e.createdAt")
    List<StaffLedgerEntry> findByStaffAndMonth(
            @Param("staffId") Long staffId, @Param("year") int year, @Param("month") int month);

    @Query("SELECT e FROM StaffLedgerEntry e WHERE YEAR(e.entryDate) = :year AND MONTH(e.entryDate) = :month " +
           "ORDER BY e.entryDate, e.createdAt")
    List<StaffLedgerEntry> findByMonth(@Param("year") int year, @Param("month") int month);
}
