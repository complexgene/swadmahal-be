package com.swadmahal.repository;

import com.swadmahal.model.StockItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockItemRepository extends JpaRepository<StockItem, Long> {

    List<StockItem> findByActiveTrueOrderByNameAsc();
}
