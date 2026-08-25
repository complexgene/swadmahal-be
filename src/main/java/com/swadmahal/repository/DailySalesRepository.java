package com.swadmahal.repository;

import com.swadmahal.model.DailySales;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DailySalesRepository extends JpaRepository<DailySales, Long> {

    Optional<DailySales> findByEntryDate(LocalDate entryDate);

    @Query("SELECT s FROM DailySales s WHERE YEAR(s.entryDate) = :year AND MONTH(s.entryDate) = :month ORDER BY s.entryDate ASC")
    List<DailySales> findByMonth(@Param("year") int year, @Param("month") int month);

    List<DailySales> findByEntryDateBetween(LocalDate from, LocalDate to);
}
