package com.swadmahal.repository;

import com.swadmahal.model.PrepChecklistItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PrepChecklistItemRepository extends JpaRepository<PrepChecklistItem, Long> {
    List<PrepChecklistItem> findByActiveTrueOrderBySortOrderAsc();
}
