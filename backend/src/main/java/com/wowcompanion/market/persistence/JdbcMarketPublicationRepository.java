package com.wowcompanion.market.persistence;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMarketPublicationRepository implements MarketPublicationRepository {
    private final JdbcTemplate jdbc;
    private final long tkHistoryBudgetBytes;

    public JdbcMarketPublicationRepository(
            JdbcTemplate jdbc,
            @Value("${app.providers.tk.history-budget-bytes:536870912}") long tkHistoryBudgetBytes) {
        if (tkHistoryBudgetBytes < 1) {
            throw new IllegalArgumentException("TK history budget must be positive.");
        }
        this.jdbc = jdbc;
        this.tkHistoryBudgetBytes = tkHistoryBudgetBytes;
    }

    @Override
    public void stageListings(UUID executionId, MarketScope market, List<ResolvedListing> listings) {
        if (listings.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
            INSERT INTO market_listing_stage
                (execution_id, market_key, item_id, provider, provider_listing_id,
                 unit_price_copper, available_quantity, time_left, provenance)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, listings, listings.size(), (statement, listing) -> {
            statement.setObject(1, executionId);
            statement.setString(2, market.key());
            statement.setLong(3, listing.itemId());
            statement.setString(4, listing.provider());
            statement.setString(5, listing.providerListingId());
            statement.setLong(6, listing.unitPriceCopper());
            if (listing.availableQuantity() == null) {
                statement.setNull(7, java.sql.Types.BIGINT);
            } else {
                statement.setLong(7, listing.availableQuantity());
            }
            statement.setString(8, listing.timeLeft());
            statement.setString(9, listing.provenance());
        });
    }

    @Override
    public void stageAggregates(
            UUID executionId, MarketScope market, Instant observedAt, List<ResolvedAggregate> aggregates) {
        if (aggregates.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
            INSERT INTO market_snapshot_stage
                (execution_id, market_key, item_id, observed_at, minimum_copper,
                 listing_weighted_median_copper, quantity_weighted_median_copper,
                 maximum_copper, maximum_verified, listing_count, total_supply,
                 supply_complete, coverage_complete, median_method, provenance)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, aggregates, aggregates.size(), (statement, aggregate) -> {
            statement.setObject(1, executionId);
            statement.setString(2, market.key());
            statement.setLong(3, aggregate.itemId());
            statement.setTimestamp(4, timestamp(observedAt));
            setLong(statement, 5, aggregate.minimumUnitPriceCopper());
            setLong(statement, 6, aggregate.listingWeightedMedianCopper());
            setLong(statement, 7, aggregate.quantityWeightedMedianCopper());
            setLong(statement, 8, aggregate.verifiedMaximumUnitPriceCopper());
            statement.setBoolean(9, aggregate.verifiedMaximumUnitPriceCopper() != null);
            setLong(statement, 10, aggregate.listingCount());
            setLong(statement, 11, aggregate.totalSupply());
            statement.setBoolean(12, aggregate.supplyComplete());
            statement.setBoolean(13, aggregate.itemCoverageComplete());
            statement.setString(14, aggregate.medianMethod());
            statement.setString(15, aggregate.provenance());
        });
    }

    @Override
    public long stagedRowCount(UUID executionId) {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM market_listing_stage WHERE execution_id = ?)
                     + (SELECT count(*) FROM market_snapshot_stage WHERE execution_id = ?)
                """, Long.class, executionId, executionId);
    }

    @Override
    public MarketCurrentPublicationPort.PublicationResult publish(
            MarketCurrentPublicationPort.CurrentBatch batch) {
        String marketKey = batch.market().key();
        Optional<MarketCurrentPublicationPort.CurrentPublicationMetadata> current =
                currentPublicationForUpdate(batch.market());

        if (current.isPresent()) {
            MarketCurrentPublicationPort.CurrentPublicationMetadata previous = current.get();
            if (batch.sourceObservedAt().isBefore(previous.observedAt())) {
                throw new OutOfOrderMarketDataException();
            }
            if (batch.sourceObservedAt().equals(previous.observedAt())) {
                boolean sameSource = batch.sourceFingerprint() != null
                        && batch.sourceFingerprint().equals(previous.sourceFingerprint());
                if (!sameSource && !batch.contentFingerprint().equals(previous.contentFingerprint())) {
                    throw new ConflictingMarketObservationException();
                }
                if (batch.contentFingerprint().equals(previous.contentFingerprint())) {
                    jdbc.update("""
                    UPDATE market_publication
                    SET retrieved_at = ?, source_cached = ?
                    WHERE id = ?
                    """, timestamp(batch.retrievedAt()), batch.cached(), previous.publicationId());
                    updateCurrentSnapshotObservationMetadata(batch, previous.publicationId());
                    publishTrackedCurrentHistory(batch);
                    return new MarketCurrentPublicationPort.PublicationResult(
                            previous.publicationId(), previous.publishedAt(), false, false);
                }
            }
            if (batch.contentFingerprint().equals(previous.contentFingerprint())) {
                jdbc.update("""
                    UPDATE market_publication
                    SET observed_at = ?, retrieved_at = ?, source_cached = ?
                    WHERE id = ?
                    """, timestamp(batch.sourceObservedAt()), timestamp(batch.retrievedAt()),
                        batch.cached(), previous.publicationId());
                updateCurrentSnapshotObservationMetadata(batch, previous.publicationId());
                publishTrackedCurrentHistory(batch);
                return new MarketCurrentPublicationPort.PublicationResult(
                        previous.publicationId(), previous.publishedAt(), false, false);
            }
        }

        MarketTotals totals = totals(batch);
        UUID publicationId = UUID.randomUUID();
        Instant publishedAt = jdbc.queryForObject("""
            INSERT INTO market_publication
                (id, execution_id, market_key, observed_at, retrieved_at,
                 published_at, content_fingerprint, source_cached, provenance,
                 coverage_complete, listing_records_supported, listing_count,
                 total_supply, supply_complete, source_fingerprint, source_item_count, mapped_item_count,
                 source_provider)
            VALUES (?, ?, ?, ?, ?, clock_timestamp(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING published_at
            """, (rs, rowNum) -> rs.getTimestamp(1).toInstant(),
                publicationId, batch.executionId(), marketKey, timestamp(batch.sourceObservedAt()),
                timestamp(batch.retrievedAt()), batch.contentFingerprint(), batch.cached(),
                batch.provenance(), batch.coverageComplete(), batch.listingRecordsSupported(),
                totals.listingCount(), totals.totalSupply(), totals.supplyComplete(),
                batch.sourceFingerprint(), batch.sourceItemCount(), batch.mappedItemCount(), batch.provider());

        if ("TK".equals(batch.provider())) {
            jdbc.update("""
                INSERT INTO market_identity_diagnostic
                    (publication_id, provider_item_id, provider_name, canonical_item_id, catalog_name,
                     candidate_canonical_item_id, candidate_name, status)
                SELECT ?, provider_item_id, provider_name, canonical_item_id, catalog_name,
                       candidate_canonical_item_id, candidate_name, status
                FROM tk_identity_diagnostic WHERE execution_id = ?
                """, publicationId, batch.executionId());
        }

        jdbc.update("""
            INSERT INTO market_listing
                (market_key, publication_id, item_id, provider, provider_listing_id,
                 unit_price_copper, available_quantity, time_left, provenance)
            SELECT market_key, ?, item_id, provider, provider_listing_id,
                   unit_price_copper, available_quantity, time_left, provenance
            FROM market_listing_stage
            WHERE execution_id = ? AND market_key = ?
            """, publicationId, batch.executionId(), marketKey);

        jdbc.update("""
            INSERT INTO market_snapshot
                (item_id, region, ruleset, faction, observed_at, retrieved_at,
                 minimum_copper, median_copper, supply, provenance, listing_count,
                 quantity_weighted_median_copper, maximum_copper, median_method,
                 supply_complete, maximum_verified, publication_id)
            SELECT item_id, ?, ?, ?, observed_at, ?, minimum_copper,
                   listing_weighted_median_copper, total_supply, provenance,
                   listing_count, quantity_weighted_median_copper, maximum_copper,
                   median_method, supply_complete, maximum_verified, ?
            FROM market_snapshot_stage
            WHERE execution_id = ? AND market_key = ?
            """, batch.market().region(), batch.market().ruleset(), batch.market().faction(),
                timestamp(batch.retrievedAt()), publicationId, batch.executionId(), marketKey);

        UUID previousPublication = current.map(
                MarketCurrentPublicationPort.CurrentPublicationMetadata::publicationId).orElse(null);
        int pointerChanges = jdbc.update("""
            INSERT INTO market_current_publication (market_key, publication_id, changed_at)
            VALUES (?, ?, clock_timestamp())
            ON CONFLICT (market_key) DO UPDATE
              SET publication_id = EXCLUDED.publication_id,
                  changed_at = EXCLUDED.changed_at
            """, marketKey, publicationId);
        if (pointerChanges != 1) {
            throw new IllegalStateException("Current market publication pointer was not updated.");
        }

        publishTrackedCurrentHistory(batch);

        if (previousPublication != null) {
            jdbc.update("DELETE FROM market_snapshot WHERE publication_id = ?", previousPublication);
            jdbc.update("DELETE FROM market_publication WHERE id = ?", previousPublication);
        }
        discardStaging(batch.executionId());

        return new MarketCurrentPublicationPort.PublicationResult(publicationId, publishedAt, true, true);
    }

    private void updateCurrentSnapshotObservationMetadata(
            MarketCurrentPublicationPort.CurrentBatch batch, UUID publicationId) {
        jdbc.update("""
                UPDATE market_snapshot snapshot
                SET observed_at = stage.observed_at, retrieved_at = ?
                FROM market_snapshot_stage stage
                WHERE snapshot.publication_id = ?
                  AND snapshot.item_id = stage.item_id
                  AND stage.execution_id = ? AND stage.market_key = ?
                """, timestamp(batch.retrievedAt()), publicationId, batch.executionId(),
                batch.market().key());
    }

    private void publishTrackedCurrentHistory(MarketCurrentPublicationPort.CurrentBatch batch) {
        if (!"TK".equals(batch.provider())) {
            return;
        }
        Instant retainFrom = batch.retrievedAt().minus(Duration.ofDays(30));
        List<ResolvedObservation> observations = jdbc.query("""
                SELECT stage.item_id, stage.observed_at, stage.minimum_copper,
                       stage.listing_weighted_median_copper,
                       stage.quantity_weighted_median_copper, stage.maximum_copper,
                       stage.listing_count, stage.total_supply, stage.supply_complete,
                       stage.median_method, stage.provenance
                FROM market_snapshot_stage stage
                WHERE stage.execution_id = ? AND stage.market_key = ?
                  AND stage.observed_at >= ?
                  AND (stage.minimum_copper IS NOT NULL
                       OR stage.quantity_weighted_median_copper IS NOT NULL)
                  AND NOT EXISTS (
                    SELECT 1 FROM market_history existing
                    WHERE existing.item_id = stage.item_id
                      AND existing.region = ? AND existing.ruleset = ? AND existing.faction = ?
                      AND existing.observed_at = stage.observed_at
                      AND existing.source_provider = 'TK'
                  )
                  AND (
                    EXISTS (
                      SELECT 1 FROM tk_history_cache cache
                      WHERE cache.market_key = stage.market_key
                        AND cache.item_id = stage.item_id
                    )
                    OR EXISTS (
                      SELECT 1 FROM market_watchlist watchlist
                      WHERE watchlist.item_id = stage.item_id
                    )
                    OR EXISTS (
                      SELECT 1 FROM market_history history
                      WHERE history.item_id = stage.item_id
                        AND history.region = ? AND history.ruleset = ? AND history.faction = ?
                        AND history.source_provider = 'TK'
                    )
                  )
                ORDER BY stage.item_id
                """, (result, row) -> new ResolvedObservation(
                result.getLong("item_id"),
                result.getTimestamp("observed_at").toInstant(),
                result.getObject("minimum_copper", Long.class),
                result.getObject("listing_weighted_median_copper", Long.class),
                result.getObject("quantity_weighted_median_copper", Long.class),
                result.getObject("maximum_copper", Long.class),
                result.getObject("listing_count", Long.class),
                result.getObject("total_supply", Long.class),
                result.getBoolean("supply_complete"),
                result.getString("median_method"),
                result.getString("provenance")),
                batch.executionId(), batch.market().key(), timestamp(retainFrom),
                batch.market().region(), batch.market().ruleset(), batch.market().faction(),
                batch.market().region(), batch.market().ruleset(), batch.market().faction());
        if (observations.isEmpty()) {
            return;
        }
        MarketHistoryPublication.Batch historyBatch = new MarketHistoryPublication.Batch(
                batch.market(), batch.provider(), batch.retrievedAt(), List.of(), retainFrom);
        publishHistory(historyBatch, observations);
    }

    @Override
    public Optional<MarketCurrentPublicationPort.CurrentPublicationMetadata> currentPublication(
            MarketScope market) {
        return readCurrentPublication(market, false);
    }

    @Override
    public boolean currentTkIdentityAvailable(long canonicalItemId, MarketScope market) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM market_current_publication current
              JOIN market_publication publication ON publication.id = current.publication_id
              JOIN market_snapshot snapshot ON snapshot.publication_id = publication.id
              JOIN catalog_item item ON item.id = snapshot.item_id
              WHERE current.market_key = ? AND publication.source_provider = 'TK'
                AND item.canonical_id = ?
            )
            """, Boolean.class, market.key(), canonicalItemId));
    }

    @Override
    public void discardStaging(UUID executionId) {
        jdbc.update("DELETE FROM market_listing_stage WHERE execution_id = ?", executionId);
        jdbc.update("DELETE FROM market_snapshot_stage WHERE execution_id = ?", executionId);
    }

    @Override
    public int publishHistory(
            MarketHistoryPublication.Batch batch,
            List<ResolvedObservation> observations) {
        boolean tk = "TK".equals(batch.provider());
        if (tk) {
            lockTkHistory();
        }
        for (int start = 0; start < observations.size(); start += 100) {
            List<ResolvedObservation> slice = observations.subList(
                    start, Math.min(start + 100, observations.size()));
            String values = String.join(",", java.util.Collections.nCopies(slice.size(),
                    "(?::bigint, ?::text, ?::text, ?::text, ?::timestamptz)"));
            String query = """
                SELECT count(*)
                FROM market_history history
                JOIN (VALUES %s) AS input(item_id, region, ruleset, faction, observed_at)
                  ON input.item_id = history.item_id
                 AND input.region = history.region
                 AND input.ruleset = history.ruleset
                 AND input.faction = history.faction
                 AND input.observed_at = history.observed_at
                WHERE history.source_provider IS DISTINCT FROM ?
                """.formatted(values);
            Object[] args = historyConflictArgs(batch, slice);
            long conflictCount = jdbc.queryForObject(query, Long.class, args);
            if (conflictCount > 0) {
                throw new ConflictingHistoryObservationException();
            }
        }

        int[][] counts = observations.isEmpty() ? new int[0][] : jdbc.batchUpdate("""
            INSERT INTO market_history
                (item_id, region, ruleset, faction, observed_at, minimum_copper,
                 median_copper, maximum_copper, supply, provenance,
                 listing_count, quantity_weighted_median_copper, median_method,
                 supply_complete, maximum_verified, source_provider, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (item_id, region, ruleset, faction, observed_at) DO UPDATE
              SET minimum_copper = EXCLUDED.minimum_copper,
                  median_copper = EXCLUDED.median_copper,
                  maximum_copper = EXCLUDED.maximum_copper,
                  supply = EXCLUDED.supply,
                  provenance = EXCLUDED.provenance,
                  listing_count = EXCLUDED.listing_count,
                  quantity_weighted_median_copper = EXCLUDED.quantity_weighted_median_copper,
                  median_method = EXCLUDED.median_method,
                  supply_complete = EXCLUDED.supply_complete,
                  maximum_verified = EXCLUDED.maximum_verified,
                  retrieved_at = EXCLUDED.retrieved_at
            WHERE market_history.source_provider = EXCLUDED.source_provider
            """, observations, Math.min(100, observations.size()), (statement, observation) -> {
            statement.setLong(1, observation.itemId());
            statement.setString(2, batch.market().region());
            statement.setString(3, batch.market().ruleset());
            statement.setString(4, batch.market().faction());
            statement.setTimestamp(5, timestamp(observation.observedAt()));
            setLong(statement, 6, observation.minimumUnitPriceCopper());
            setLong(statement, 7, observation.listingWeightedMedianCopper());
            setLong(statement, 8, observation.verifiedMaximumUnitPriceCopper());
            setLong(statement, 9, observation.totalSupply());
            statement.setString(10, observation.provenance());
            setLong(statement, 11, observation.listingCount());
            setLong(statement, 12, observation.quantityWeightedMedianCopper());
            statement.setString(13, observation.medianMethod());
            statement.setBoolean(14, observation.supplyComplete());
            statement.setBoolean(15, observation.verifiedMaximumUnitPriceCopper() != null);
            statement.setString(16, batch.provider());
            statement.setTimestamp(17, timestamp(batch.retrievedAt()));
        });
        if (tk) {
            cleanupTkHistory(batch.retainFrom(), 5000);
            evictTkHistory(batch.market(), observations.stream()
                    .map(ResolvedObservation::itemId).distinct().toList());
        } else {
            jdbc.update("""
                DELETE FROM market_history
                WHERE source_provider = ? AND observed_at < ?
                """, batch.provider(), timestamp(batch.retainFrom()));
        }
        return java.util.Arrays.stream(counts)
                .flatMapToInt(java.util.Arrays::stream)
                .sum();
    }

    @Override
    public int cleanupTkHistory(Instant retainFrom, int limit) {
        lockTkHistory();
        int historyDeleted = jdbc.update("""
                DELETE FROM market_history
                WHERE id IN (
                    SELECT id FROM market_history
                    WHERE source_provider = 'TK' AND observed_at < ?
                    ORDER BY observed_at, id
                    LIMIT ?
                )
                """, timestamp(retainFrom), limit);
        int cacheDeleted = jdbc.update("""
                DELETE FROM tk_history_cache WHERE (market_key, item_id) IN (
                    SELECT market_key, item_id FROM tk_history_cache
                    WHERE checked_at < ?
                    ORDER BY checked_at, market_key, item_id
                    LIMIT ?
                )
                """, timestamp(retainFrom), limit);
        return historyDeleted + cacheDeleted;
    }

    private void lockTkHistory() {
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('tk-history-budget'))");
    }

    @Override
    public void enforceTkHistoryBudget() {
        lockTkHistory();
        evictTkHistory(null, List.of());
    }

    private void evictTkHistory(MarketScope protectedMarket, List<Long> protectedItems) {
        while (true) {
            Long logicalBytes = jdbc.queryForObject(
                    "SELECT logical_bytes FROM tk_history_budget WHERE singleton_id = 1", Long.class);
            if (logicalBytes == null) {
                throw new IllegalStateException("TK history budget is unavailable.");
            }
            if (logicalBytes <= tkHistoryBudgetBytes) {
                return;
            }
            String protection = protectedItems.isEmpty() ? "" : """
                    AND NOT (history.region = ? AND history.ruleset = ? AND history.faction = ?
                        AND history.item_id IN (%s))
                    """.formatted(String.join(",", java.util.Collections.nCopies(protectedItems.size(), "?")));
            List<Object> args = new java.util.ArrayList<>();
            if (!protectedItems.isEmpty()) {
                args.add(protectedMarket.region());
                args.add(protectedMarket.ruleset());
                args.add(protectedMarket.faction());
                args.addAll(protectedItems);
            }
            List<HistoryGroup> candidates = jdbc.query("""
                    SELECT history.item_id, history.region, history.ruleset, history.faction
                    FROM market_history history
                    LEFT JOIN tk_history_cache cache ON cache.item_id = history.item_id
                        AND cache.market_key = history.region || '|' || history.ruleset || '|' || history.faction
                    WHERE history.source_provider = 'TK'
                    """ + protection + """
                    GROUP BY history.item_id, history.region, history.ruleset, history.faction,
                             cache.last_accessed_at
                    ORDER BY COALESCE(cache.last_accessed_at, MIN(history.retrieved_at),
                                      MIN(history.observed_at)),
                             history.item_id, history.region, history.ruleset, history.faction
                    LIMIT 1
                    """, (rs, row) -> new HistoryGroup(rs.getLong("item_id"),
                    rs.getString("region"), rs.getString("ruleset"), rs.getString("faction")),
                    args.toArray());
            if (candidates.isEmpty()) {
                throw new InvalidRequestException("TK_HISTORY_CACHE_FULL",
                        "The requested TK history exceeds its logical size limit.");
            }
            HistoryGroup candidate = candidates.get(0);
            jdbc.update("""
                    DELETE FROM market_history WHERE source_provider = 'TK'
                      AND item_id = ? AND region = ? AND ruleset = ? AND faction = ?
                    """, candidate.itemId(), candidate.region(), candidate.ruleset(), candidate.faction());
            jdbc.update("DELETE FROM tk_history_cache WHERE item_id = ? AND market_key = ?",
                    candidate.itemId(), candidate.region() + "|" + candidate.ruleset() + "|" + candidate.faction());
        }
    }

    private record HistoryGroup(long itemId, String region, String ruleset, String faction) {}

    private Optional<MarketCurrentPublicationPort.CurrentPublicationMetadata> currentPublicationForUpdate(
            MarketScope market) {
        return readCurrentPublication(market, true);
    }

    private Optional<MarketCurrentPublicationPort.CurrentPublicationMetadata> readCurrentPublication(
            MarketScope market, boolean forUpdate) {
        String lockClause = forUpdate ? " FOR UPDATE" : "";
        return jdbc.query("""
            SELECT publication.id, publication.observed_at, publication.retrieved_at,
                   publication.published_at, publication.content_fingerprint, publication.source_fingerprint
            FROM market_current_publication current
            JOIN market_publication publication ON publication.id = current.publication_id
            WHERE current.market_key = ?
            """ + lockClause, rs -> rs.next()
                ? Optional.of(new MarketCurrentPublicationPort.CurrentPublicationMetadata(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("observed_at").toInstant(),
                        rs.getTimestamp("retrieved_at").toInstant(),
                        rs.getTimestamp("published_at").toInstant(),
                        rs.getString("content_fingerprint"),
                        rs.getString("source_fingerprint")))
                : Optional.empty(), market.key());
    }

    private MarketTotals totals(MarketCurrentPublicationPort.CurrentBatch batch) {
        if (!batch.coverageComplete()) {
            return new MarketTotals(null, null, false);
        }
        if (batch.listingRecordsSupported()) {
            return jdbc.queryForObject("""
                SELECT count(*)::BIGINT,
                       CASE WHEN count(*) = 0 THEN ?::BIGINT
                            WHEN count(available_quantity) = count(*) THEN sum(available_quantity)
                            ELSE NULL END,
                       CASE WHEN count(*) = 0 THEN ?
                            ELSE count(available_quantity) = count(*) END
                FROM market_listing_stage
                WHERE execution_id = ? AND market_key = ?
                """, (rs, rowNum) -> new MarketTotals(
                        rs.getLong(1), nullableLong(rs, 2), rs.getBoolean(3)),
                    batch.coverageComplete() ? 0L : null,
                    batch.coverageComplete(), batch.executionId(), batch.market().key());
        }
        return jdbc.queryForObject("""
            SELECT CASE WHEN count(*) = 0 AND ? THEN 0
                        WHEN count(*) = count(listing_count) THEN sum(listing_count)
                        ELSE NULL END,
                   CASE WHEN count(*) = 0 AND ? THEN 0
                        WHEN count(*) = count(total_supply)
                         AND bool_and(supply_complete) THEN sum(total_supply)
                        ELSE NULL END,
                   CASE WHEN count(*) = 0 THEN ?
                        ELSE count(*) = count(total_supply) AND bool_and(supply_complete) END
            FROM market_snapshot_stage
            WHERE execution_id = ? AND market_key = ?
            """, (rs, rowNum) -> new MarketTotals(
                    nullableLong(rs, 1), nullableLong(rs, 2), rs.getBoolean(3)),
                batch.coverageComplete(), batch.coverageComplete(),
                batch.coverageComplete(), batch.executionId(), batch.market().key());
    }

    private static Object[] historyConflictArgs(
            MarketHistoryPublication.Batch batch, List<ResolvedObservation> observations) {
        Object[] args = new Object[observations.size() * 5 + 1];
        int index = 0;
        for (ResolvedObservation observation : observations) {
            args[index++] = observation.itemId();
            args[index++] = batch.market().region();
            args[index++] = batch.market().ruleset();
            args[index++] = batch.market().faction();
            args[index++] = Timestamp.from(observation.observedAt());
        }
        args[index] = batch.provider();
        return args;
    }

    private static void setLong(java.sql.PreparedStatement statement, int index, Long value)
            throws java.sql.SQLException {
        if (value == null) {
            statement.setNull(index, java.sql.Types.BIGINT);
        } else {
            statement.setLong(index, value);
        }
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Long nullableLong(java.sql.ResultSet resultSet, int index)
            throws java.sql.SQLException {
        long value = resultSet.getLong(index);
        return resultSet.wasNull() ? null : value;
    }

    private record MarketTotals(Long listingCount, Long totalSupply, boolean supplyComplete) {}
}
