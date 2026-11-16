package com.swadmahal.repository;

import com.swadmahal.model.StaffAttendance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface StaffAttendanceRepository extends JpaRepository<StaffAttendance, Long> {

    @Query("SELECT a FROM StaffAttendance a WHERE YEAR(a.entryDate) = :year AND MONTH(a.entryDate) = :month " +
           "ORDER BY a.entryDate")
    List<StaffAttendance> findByMonth(@Param("year") int year, @Param("month") int month);

    Optional<StaffAttendance> findByStaffIdAndEntryDate(Long staffId, LocalDate entryDate);
}
