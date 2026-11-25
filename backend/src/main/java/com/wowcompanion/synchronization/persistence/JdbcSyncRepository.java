package com.wowcompanion.synchronization.persistence;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSyncRepository implements SyncRepository {
    private final JdbcTemplate jdbc;

    public JdbcSyncRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> status() {
        return jdbc.queryForList("""
            SELECT workflow, status, last_attempt_at AS "lastAttemptAt",
                   last_success_at AS "lastSuccessAt", observed_at AS "observedAt",
                   next_eligible_at AS "nextEligibleAt", failure_reason AS "failureReason"
            FROM sync_workflow ORDER BY workflow
            """);
    }

    @Override
    public List<Map<String, Object>> attempts() {
        return jdbc.queryForList("""
            SELECT workflow, started_at AS "startedAt", completed_at AS "completedAt",
                   status, failure_reason AS "failureReason"
            FROM sync_attempt ORDER BY started_at DESC LIMIT 100
            """);
    }
}
