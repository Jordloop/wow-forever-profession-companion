package com.wowcompanion.synchronization.persistence;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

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

    @Transactional
    public void recordAccess(String marketKey, long canonicalItemId, Instant accessedAt) {
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('tk-history-budget'))");
        jdbc.update("""
                UPDATE tk_history_cache SET last_accessed_at = GREATEST(last_accessed_at, ?)
                WHERE market_key = ? AND item_id = (
                    SELECT id FROM catalog_item WHERE canonical_id = ?
                )
                """, Timestamp.from(accessedAt), marketKey, canonicalItemId);
    }

    public void markFetched(String marketKey, long canonicalItemId, long providerItemId,
                            Instant checkedAt) {
        int changed = jdbc.update("""
                INSERT INTO tk_history_cache
                    (market_key, item_id, provider_item_id, checked_at, last_accessed_at)
                SELECT ?, id, ?, ?, ? FROM catalog_item WHERE canonical_id = ?
                ON CONFLICT (market_key, item_id) DO UPDATE
                  SET provider_item_id = EXCLUDED.provider_item_id,
                      checked_at = EXCLUDED.checked_at,
                      last_accessed_at = GREATEST(tk_history_cache.last_accessed_at, EXCLUDED.last_accessed_at)
                """, marketKey, providerItemId, Timestamp.from(checkedAt), Timestamp.from(checkedAt),
                canonicalItemId);
        if (changed != 1) {
            throw new IllegalStateException("TK history cache item disappeared.");
        }
    }
}
