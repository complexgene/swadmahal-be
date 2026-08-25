package com.swadmahal.repository;

import com.swadmahal.model.StaffCall;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface StaffCallRepository extends JpaRepository<StaffCall, Long> {

    List<StaffCall> findByResolvedFalseOrderByCalledAtAsc();

    @Modifying
    @Transactional
    @Query("UPDATE StaffCall s SET s.resolved = true WHERE s.id = :id")
    int resolveById(Long id);
}
