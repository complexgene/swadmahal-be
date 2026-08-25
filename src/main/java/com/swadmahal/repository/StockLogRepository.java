package com.swadmahal.repository;

import com.swadmahal.model.StockLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface StockLogRepository extends JpaRepository<StockLog, Long> {

    @Query("SELECT sl FROM StockLog sl JOIN FETCH sl.stockItem si WHERE sl.entryDate = :date ORDER BY si.name ASC")
    List<StockLog> findByEntryDateOrderByStockItemNameAsc(@Param("date") LocalDate date);

    Optional<StockLog> findByStockItemIdAndEntryDate(Long stockItemId, LocalDate date);

    @Query("SELECT DISTINCT sl.entryDate FROM StockLog sl ORDER BY sl.entryDate DESC")
    List<LocalDate> findDistinctEntryDates();

    @Query("SELECT sl FROM StockLog sl WHERE sl.entryDate = :date AND sl.quantity <= sl.stockItem.thresholdQuantity")
    List<StockLog> findBelowThresholdForDate(@Param("date") LocalDate date);

    @Query("SELECT sl FROM StockLog sl WHERE YEAR(sl.entryDate) = :year AND MONTH(sl.entryDate) = :month ORDER BY sl.entryDate ASC, sl.stockItem.name ASC")
    List<StockLog> findByMonth(@Param("year") int year, @Param("month") int month);

    /** Returns the single most recent log entry for each stock item (latest entryDate wins). */
    @Query("SELECT sl FROM StockLog sl JOIN FETCH sl.stockItem si " +
           "WHERE sl.entryDate = (SELECT MAX(sl2.entryDate) FROM StockLog sl2 WHERE sl2.stockItem.id = sl.stockItem.id) " +
           "ORDER BY si.name ASC")
    List<StockLog> findLatestPerItem();
}
