package com.wowcompanion.synchronization.persistence;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;

@Component
public final class ForeverDbDailyRequestBudget implements Runnable {
    private static final String RESERVE_REQUEST = """
        INSERT INTO foreverdb_request_budget (singleton_id, quota_date, request_count)
        VALUES (1, (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date, 1)
        ON CONFLICT (singleton_id) DO UPDATE
          SET quota_date = EXCLUDED.quota_date,
              request_count = CASE
                  WHEN foreverdb_request_budget.quota_date = EXCLUDED.quota_date
                  THEN foreverdb_request_budget.request_count + 1
                  ELSE 1
              END
          WHERE foreverdb_request_budget.quota_date <> EXCLUDED.quota_date
             OR foreverdb_request_budget.request_count < 5000
        RETURNING request_count
        """;

    private final JdbcTemplate jdbc;

    public ForeverDbDailyRequestBudget(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run() {
        try {
            jdbc.queryForObject(RESERVE_REQUEST, Integer.class);
        } catch (EmptyResultDataAccessException exception) {
            throw new SyncProviderException(
                    FailureClassification.UNAVAILABLE,
                    "FOREVERDB_FREE_DAILY_REQUEST_LIMIT",
                    null);
        }
    }
}
