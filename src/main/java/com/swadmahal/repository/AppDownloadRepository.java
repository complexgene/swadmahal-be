package com.swadmahal.repository;

import com.swadmahal.model.AppDownload;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface AppDownloadRepository extends JpaRepository<AppDownload, Long> {

    @Query("SELECT d FROM AppDownload d WHERE d.downloadedAt >= :from AND d.downloadedAt <= :to")
    List<AppDownload> findByDateRange(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
