package com.swadmahal.repository;

import com.swadmahal.model.ClosingTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClosingTaskRepository extends JpaRepository<ClosingTask, Long> {
    List<ClosingTask> findByActiveTrueOrderBySortOrderAscIdAsc();
}
