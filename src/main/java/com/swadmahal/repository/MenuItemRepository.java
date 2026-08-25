package com.swadmahal.repository;

import com.swadmahal.model.MenuItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface MenuItemRepository extends JpaRepository<MenuItem, String> {

    List<MenuItem> findByActiveTrueOrderByCategoryAscNameAsc();

    @Modifying
    @Transactional
    @Query("UPDATE MenuItem m SET m.outOfStock = :oos WHERE m.id = :id")
    int setOutOfStock(String id, boolean oos);
}
