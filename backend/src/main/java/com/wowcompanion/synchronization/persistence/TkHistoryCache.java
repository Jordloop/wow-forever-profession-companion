package com.wowcompanion.synchronization.persistence;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TkHistoryCache {
    private final JdbcTemplate jdbc;

    public TkHistoryCache(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean fresh(String marketKey, long canonicalItemId, long providerItemId,
                         Instant oldest, Instant now) {
        Boolean fresh = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM tk_history_cache cache
                    JOIN catalog_item item ON item.id = cache.item_id
                    WHERE cache.market_key = ? AND item.canonical_id = ?
                      AND cache.provider_item_id = ? AND cache.checked_at > ?
                      AND cache.checked_at <= ?
                )
                """, Boolean.class, marketKey, canonicalItemId, providerItemId,
                Timestamp.from(oldest), Timestamp.from(now));
        return Boolean.TRUE.equals(fresh);
    }

    public void markFetched(String marketKey, long canonicalItemId, long providerItemId,
                            Instant checkedAt) {
        int changed = jdbc.update("""
                INSERT INTO tk_history_cache (market_key, item_id, provider_item_id, checked_at)
                SELECT ?, id, ?, ? FROM catalog_item WHERE canonical_id = ?
                ON CONFLICT (market_key, item_id) DO UPDATE
                  SET provider_item_id = EXCLUDED.provider_item_id,
                      checked_at = EXCLUDED.checked_at
                """, marketKey, providerItemId, Timestamp.from(checkedAt), canonicalItemId);
        if (changed != 1) {
            throw new IllegalStateException("TK history cache item disappeared.");
        }
    }
}
