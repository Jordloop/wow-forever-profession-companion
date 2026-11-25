package com.wowcompanion.market.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMarketRepository implements MarketRepository {
    private final JdbcTemplate jdbc;

    public JdbcMarketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Map<String, Object>> snapshot(long internalItemId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT minimum_copper AS "minimumCopper", median_copper AS "medianCopper",
                   supply, observed_at AS "observedAt", retrieved_at AS "retrievedAt",
                   provenance, region, ruleset, faction
            FROM market_snapshot
            WHERE item_id = ?
            ORDER BY observed_at DESC LIMIT 1
            """, internalItemId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<Map<String, Object>> history(long internalItemId) {
        return jdbc.queryForList("""
            SELECT observed_at AS "observedAt", minimum_copper AS "minimumCopper",
                   median_copper AS "medianCopper", maximum_copper AS "maximumCopper",
                   supply, provenance
            FROM market_history
            WHERE item_id = ?
            ORDER BY observed_at DESC
            LIMIT 168
            """, internalItemId);
    }

    @Override
    public List<Map<String, Object>> watchlist() {
        return jdbc.queryForList("""
            SELECT w.item_id AS "internalItemId",
                   s.minimum_copper AS "minimumCopper", s.median_copper AS "medianCopper",
                   s.observed_at AS "observedAt", s.retrieved_at AS "retrievedAt",
                   s.provenance
            FROM market_watchlist w
            LEFT JOIN LATERAL (
                SELECT * FROM market_snapshot s
                WHERE s.item_id = w.item_id
                ORDER BY observed_at DESC LIMIT 1
            ) s ON TRUE
            """);
    }

    @Override
    public boolean addWatchlist(long internalItemId) {
        return jdbc.update("""
            INSERT INTO market_watchlist (item_id)
            VALUES (?) ON CONFLICT (item_id) DO NOTHING
            """, internalItemId) > 0;
    }

    @Override
    public void removeWatchlist(long internalItemId) {
        jdbc.update("DELETE FROM market_watchlist WHERE item_id = ?", internalItemId);
    }
}
