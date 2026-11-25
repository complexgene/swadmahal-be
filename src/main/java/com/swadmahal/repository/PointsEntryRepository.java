package com.swadmahal.repository;

import com.swadmahal.model.PointsEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PointsEntryRepository extends JpaRepository<PointsEntry, Long> {

    List<PointsEntry> findByPhoneOrderByCreatedAtAscIdAsc(String phone);

    List<PointsEntry> findByType(PointsEntry.Type type);

    boolean existsByDedupeKey(String dedupeKey);

    List<PointsEntry> findAllByOrderByCreatedAtDesc();
}
