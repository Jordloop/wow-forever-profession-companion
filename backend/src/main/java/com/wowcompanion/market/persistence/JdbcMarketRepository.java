package com.wowcompanion.market.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.wowcompanion.market.application.MarketScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMarketRepository implements MarketRepository {
    private final JdbcTemplate jdbc;

    public JdbcMarketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Map<String, Object>> currentCoverage(MarketScope market) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT current.market_key AS "marketKey", TRUE AS "sourceComplete",
                   publication.coverage_complete AS "mappingComplete",
                   publication.source_item_count AS "totalItems",
                   publication.mapped_item_count AS "mappedItems",
                   publication.source_item_count - publication.mapped_item_count AS "unresolvedItems",
                   publication.execution_id AS "executionId",
                   publication.observed_at AS "observedAt"
            FROM market_current_publication current
            JOIN market_publication publication ON publication.id = current.publication_id
            WHERE current.market_key = ? AND publication.source_item_count IS NOT NULL
            """, market.key());
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        normalizeTimestamps(rows.get(0), "observedAt");
        return Optional.of(rows.get(0));
    }

    @Override
    public Optional<Map<String, Object>> snapshot(long internalItemId, MarketScope market) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT snapshot.minimum_copper AS "minimumCopper",
                   snapshot.median_copper AS "medianCopper",
                   snapshot.quantity_weighted_median_copper AS "quantityWeightedMedianCopper",
                   CASE
                     WHEN snapshot.id IS NULL THEN 0::BIGINT
                     WHEN snapshot.supply_complete THEN snapshot.supply
                     ELSE NULL
                   END AS supply,
                   CASE WHEN snapshot.id IS NULL THEN 0::BIGINT
                        ELSE snapshot.listing_count END AS "listingCount",
                   CASE WHEN snapshot.maximum_verified
                        THEN snapshot.maximum_copper ELSE NULL END AS "maximumCopper",
                   COALESCE(snapshot.maximum_verified, FALSE) AS "maximumVerified",
                   COALESCE(snapshot.provenance, publication.provenance) AS provenance,
                   ? AS region, ? AS ruleset, ? AS faction,
                   publication.observed_at AS "observedAt",
                   publication.retrieved_at AS "retrievedAt",
                   publication.published_at AS "publishedAt",
                   publication.listing_records_supported AS "listingRecordsSupported",
                   COALESCE(snapshot.median_method, 'UNKNOWN') AS "medianMethod",
                   CASE WHEN snapshot.id IS NULL THEN TRUE
                        ELSE snapshot.supply_complete END AS "supplyComplete"
            FROM market_current_publication current
            JOIN market_publication publication
              ON publication.id = current.publication_id
            LEFT JOIN market_snapshot snapshot
              ON snapshot.publication_id = publication.id AND snapshot.item_id = ?
            WHERE current.market_key = ?
              AND (snapshot.id IS NOT NULL
                   OR (publication.coverage_complete
                       AND publication.listing_records_supported))
            LIMIT 1
            """, market.region(), market.ruleset(), market.faction(), internalItemId, market.key());
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        normalizeTimestamps(rows.get(0), "observedAt", "retrievedAt", "publishedAt");
        return Optional.of(rows.get(0));
    }

    @Override
    public List<Map<String, Object>> history(long internalItemId, MarketScope market) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT observed_at AS "observedAt", minimum_copper AS "minimumCopper",
                   median_copper AS "medianCopper",
                   quantity_weighted_median_copper AS "quantityWeightedMedianCopper",
                   listing_count AS "listingCount",
                   CASE WHEN maximum_verified THEN maximum_copper ELSE NULL END AS "maximumCopper",
                   maximum_verified AS "maximumVerified",
                   CASE WHEN supply_complete THEN supply ELSE NULL END AS supply,
                   supply_complete AS "supplyComplete",
                   median_method AS "medianMethod", provenance, retrieved_at AS "retrievedAt"
            FROM market_history history
            WHERE item_id = ? AND region = ? AND ruleset = ? AND faction = ?
              AND observed_at >= CURRENT_TIMESTAMP - INTERVAL '7 days'
              AND (source_provider IS DISTINCT FROM 'TK' OR EXISTS (
                  SELECT 1 FROM market_current_publication current
                  JOIN market_publication publication ON publication.id = current.publication_id
                  JOIN market_snapshot snapshot ON snapshot.publication_id = publication.id
                  WHERE current.market_key = ? AND publication.source_provider = 'TK'
                    AND snapshot.item_id = history.item_id
              ))
            ORDER BY observed_at DESC
            """, internalItemId, market.region(), market.ruleset(), market.faction(), market.key());
        rows.forEach(row -> normalizeTimestamps(row, "observedAt", "retrievedAt"));
        return rows;
    }

    @Override
    public List<MarketHistoryPoint> historyForAnalytics(
            Set<Long> internalItemIds, MarketScope market, Instant from, Instant until) {
        if (internalItemIds.isEmpty()) {
            return List.of();
        }
        if (!from.isBefore(until) || internalItemIds.stream().anyMatch(id -> id <= 0)) {
            throw new IllegalArgumentException("Invalid historical analytics query bounds.");
        }
        List<Long> itemIds = internalItemIds.stream().sorted().toList();
        String placeholders = String.join(", ", Collections.nCopies(itemIds.size(), "?"));
        String sql = """
            SELECT item_id, observed_at, minimum_copper, quantity_weighted_median_copper
            FROM market_history
            WHERE item_id IN (%s)
              AND region = ? AND ruleset = ? AND faction = ?
              AND source_provider = 'TK'
              AND observed_at >= ? AND observed_at < ?
            ORDER BY item_id, observed_at
            """.formatted(placeholders);
        List<Object> arguments = new ArrayList<>(itemIds);
        arguments.add(market.region());
        arguments.add(market.ruleset());
        arguments.add(market.faction());
        arguments.add(Timestamp.from(from));
        arguments.add(Timestamp.from(until));
        return jdbc.query(sql, (result, row) -> new MarketHistoryPoint(
                result.getLong("item_id"),
                result.getTimestamp("observed_at").toInstant(),
                result.getObject("minimum_copper", Long.class),
                result.getObject("quantity_weighted_median_copper", Long.class)),
                arguments.toArray());
    }

    @Override
    public List<Map<String, Object>> listings(
            long internalItemId, MarketScope market, int limit, int offset) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT listing.provider_listing_id AS "providerListingId",
                   listing.unit_price_copper AS "unitPriceCopper",
                   listing.available_quantity AS "availableQuantity",
                   listing.time_left AS "timeLeft", listing.provider,
                   listing.provenance, publication.observed_at AS "observedAt",
                   publication.retrieved_at AS "retrievedAt",
                   publication.published_at AS "publishedAt"
            FROM market_current_publication current
            JOIN market_publication publication
              ON publication.id = current.publication_id
            JOIN market_listing listing
              ON listing.publication_id = publication.id
            WHERE current.market_key = ? AND listing.item_id = ?
            ORDER BY listing.unit_price_copper, listing.id
            LIMIT ? OFFSET ?
            """, market.key(), internalItemId, limit, offset);
        rows.forEach(row ->
                normalizeTimestamps(row, "observedAt", "retrievedAt", "publishedAt"));
        return rows;
    }

    @Override
    public List<Map<String, Object>> watchlist(MarketScope market) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT w.item_id AS "internalItemId",
                   s.minimum_copper AS "minimumCopper",
                   s.median_copper AS "medianCopper",
                   s.quantity_weighted_median_copper AS "quantityWeightedMedianCopper",
                   CASE
                     WHEN s.id IS NULL AND publication.coverage_complete
                          AND publication.listing_records_supported THEN 0::BIGINT
                     WHEN s.supply_complete THEN s.supply
                     ELSE NULL
                   END AS supply,
                   CASE WHEN s.id IS NULL AND publication.coverage_complete
                             AND publication.listing_records_supported THEN 0::BIGINT
                        ELSE s.listing_count END AS "listingCount",
                   CASE WHEN s.maximum_verified THEN s.maximum_copper ELSE NULL END AS "maximumCopper",
                   COALESCE(s.maximum_verified, FALSE) AS "maximumVerified",
                   COALESCE(publication.observed_at, s.observed_at) AS "observedAt",
                   COALESCE(publication.retrieved_at, s.retrieved_at) AS "retrievedAt",
                   publication.published_at AS "publishedAt",
                   publication.listing_records_supported AS "listingRecordsSupported",
                   CASE WHEN s.id IS NULL AND publication.coverage_complete
                             AND publication.listing_records_supported THEN TRUE
                        ELSE s.supply_complete END AS "supplyComplete",
                   COALESCE(s.provenance, publication.provenance) AS provenance
            FROM market_watchlist w
            LEFT JOIN market_current_publication current
              ON current.market_key = ?
            LEFT JOIN market_publication publication
              ON publication.id = current.publication_id
            LEFT JOIN market_snapshot s
              ON s.publication_id = publication.id AND s.item_id = w.item_id
            """, market.key());
        rows.forEach(row ->
                normalizeTimestamps(row, "observedAt", "retrievedAt", "publishedAt"));
        return rows;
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

    private static void normalizeTimestamps(Map<String, Object> entry, String... fields) {
        for (String field : fields) {
            Object value = entry.get(field);
            if (value == null || value instanceof Instant) {
                continue;
            }
            if (value instanceof Timestamp timestamp) {
                entry.put(field, timestamp.toInstant());
            } else if (value instanceof OffsetDateTime dateTime) {
                entry.put(field, dateTime.toInstant());
            } else {
                throw new IllegalStateException(
                        "Unexpected database timestamp type for market field " + field + ".");
            }
        }
    }
}
