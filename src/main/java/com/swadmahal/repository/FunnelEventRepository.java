package com.swadmahal.repository;

import com.swadmahal.model.FunnelEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface FunnelEventRepository extends JpaRepository<FunnelEvent, Long> {

    boolean existsByDayAndStageAndVisitorId(LocalDate day, FunnelEvent.Stage stage, String visitorId);

    /** [stage, count] rows for one day. */
    @Query("SELECT e.stage, COUNT(e) FROM FunnelEvent e WHERE e.day = :day GROUP BY e.stage")
    List<Object[]> countByStage(@Param("day") LocalDate day);
}
