package com.swadmahal.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * One-time backfill for the prep-checklist-item → prep-checklist-slot
 * migration (introduced when items moved from a single target_time to
 * multiple named slots, to support tasks needing more than one check-in a
 * day). Reads the legacy target_time/checked_at/checked_date columns that
 * still exist on prep_checklist_items (ddl-auto=update never drops columns)
 * and creates one slot per item that doesn't have any slots yet.
 *
 * Idempotent and safe to run on every startup — items that already have a
 * slot (either migrated already, or created fresh after this went live)
 * are skipped via the NOT EXISTS check.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PrepChecklistSlotMigration implements ApplicationRunner {

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        Integer migrated = jdbc.update(
                "INSERT INTO prep_checklist_slots (item_id, target_time, checked_at, checked_date) " +
                "SELECT i.id, COALESCE(i.target_time, '18:00:00'), i.checked_at, i.checked_date " +
                "FROM prep_checklist_items i " +
                "WHERE i.active = 1 " +
                "AND NOT EXISTS (SELECT 1 FROM prep_checklist_slots s WHERE s.item_id = i.id)"
        );
        if (migrated != null && migrated > 0) {
            log.info("[PrepChecklistSlotMigration] Backfilled {} slot(s) from legacy item columns", migrated);
        }
    }
}
