package com.wowcompanion.synchronization.persistence;

import java.time.Instant;
import java.sql.Timestamp;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class TkMarketPollLimiter {
    private final JdbcTemplate jdbc;

    public TkMarketPollLimiter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void checkCooldown() {
        var retry = jdbc.query("""
                SELECT retry_after FROM tk_provider_cooldown
                WHERE singleton_id = 1 AND retry_after > clock_timestamp()
                """, (rs, row) -> rs.getTimestamp(1).toInstant());
        if (!retry.isEmpty()) {
            throw new SyncProviderException(
                    FailureClassification.RATE_LIMITED, "TK_RATE_LIMITED", retry.getFirst());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deferUntil(Instant retryAfter) {
        jdbc.update("""
                INSERT INTO tk_provider_cooldown (singleton_id, retry_after)
                VALUES (1, ?)
                ON CONFLICT (singleton_id) DO UPDATE
                  SET retry_after = GREATEST(tk_provider_cooldown.retry_after, EXCLUDED.retry_after)
                """, Timestamp.from(retryAfter));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserve(String marketKey) {
        var reservation = jdbc.query("""
                INSERT INTO tk_market_poll (market_key, last_requested_at)
                VALUES (?, clock_timestamp())
                ON CONFLICT (market_key) DO UPDATE
                  SET last_requested_at = EXCLUDED.last_requested_at
                  WHERE tk_market_poll.last_requested_at <= EXCLUDED.last_requested_at - INTERVAL '1 hour'
                RETURNING last_requested_at
                """, (rs, row) -> rs.getTimestamp(1).toInstant(), marketKey);
        if (reservation.isEmpty()) {
            Instant retryAt = jdbc.queryForObject("""
                    SELECT last_requested_at + INTERVAL '1 hour'
                    FROM tk_market_poll WHERE market_key = ?
                    """, (rs, row) -> rs.getTimestamp(1).toInstant(), marketKey);
            throw new SyncProviderException(
                    FailureClassification.RATE_LIMITED, "TK_MARKET_POLL_LIMIT", retryAt);
        }
    }
}
