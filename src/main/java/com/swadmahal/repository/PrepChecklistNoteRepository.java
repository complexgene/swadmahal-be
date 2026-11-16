package com.swadmahal.repository;

import com.swadmahal.model.PrepChecklistNote;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface PrepChecklistNoteRepository extends JpaRepository<PrepChecklistNote, Long> {
    List<PrepChecklistNote> findByDateBetweenOrderByCreatedAtDesc(LocalDate start, LocalDate end);
}
