package com.swadmahal.repository;

import com.swadmahal.model.StockNeeded;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface StockNeededRepository extends JpaRepository<StockNeeded, Long> {
    List<StockNeeded> findAllByOrderByEntryDateDescCreatedAtDesc();
    List<StockNeeded> findAllByEntryDateOrderByCreatedAtAsc(LocalDate entryDate);
    Optional<StockNeeded> findFirstByEntryDateOrderByCreatedAtDesc(LocalDate entryDate);
}
