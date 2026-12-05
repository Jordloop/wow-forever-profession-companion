package com.wowcompanion.market.application;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.persistence.MarketPublicationRepository;
import com.wowcompanion.market.persistence.ConflictingMarketObservationException;
import com.wowcompanion.market.persistence.OutOfOrderMarketDataException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MarketPublicationService
        implements MarketCurrentPublicationPort, MarketHistoryPublication {
    private static final int MAX_STAGE_BATCH_SIZE = 500;

    private final MarketPublicationRepository repository;
    private final CatalogLookup catalog;
    private final TkHistoryCleanup historyCleanup;
    private final long maximumStageRows;

    @Override
    public boolean currentTkIdentityAvailable(long canonicalItemId, MarketScope market) {
        return repository.currentTkIdentityAvailable(canonicalItemId, market);
    }

    public MarketPublicationService(
            MarketPublicationRepository repository,
            CatalogLookup catalog,
            TkHistoryCleanup historyCleanup,
            @Value("${app.synchronization.market.maximum-stage-rows:200000}")
                    long maximumStageRows) {
        if (maximumStageRows < 1) {
            throw new IllegalArgumentException("Market staging row limit must be positive.");
        }
        this.repository = repository;
        this.catalog = catalog;
        this.historyCleanup = historyCleanup;
        this.maximumStageRows = maximumStageRows;
    }

    @Override
    public void cleanupTkHistory() {
        historyCleanup.cleanup();
    }

    @Override
    @Transactional
    public void stageListings(UUID executionId, MarketScope market, List<Listing> listings) {
        if (listings.size() > MAX_STAGE_BATCH_SIZE) {
            throw new MarketPublicationValidationException("MARKET_STAGE_BATCH_TOO_LARGE");
        }
        ensureStagingCapacity(executionId, listings.size());
        Map<Long, CatalogLookup.Item> items = resolveItems(
                listings.stream().map(Listing::canonicalItemId).collect(Collectors.toSet()));
        List<MarketPublicationRepository.ResolvedListing> resolved = listings.stream()
                .map(listing -> {
                    if (listing.unitPriceCopper() < 0
                            || listing.availableQuantity() != null
                            && listing.availableQuantity() <= 0
                            || listing.provider() == null || listing.provider().isBlank()
                            || listing.provenance() == null || listing.provenance().isBlank()) {
                        throw new MarketPublicationValidationException("MARKET_LISTING_INVALID");
                    }
                    return new MarketPublicationRepository.ResolvedListing(
                            requireItem(items, listing.canonicalItemId()).internalId(),
                            listing.provider(), listing.providerListingId(),
                            listing.unitPriceCopper(), listing.availableQuantity(),
                            listing.timeLeft(), listing.provenance());
                })
                .toList();
        repository.stageListings(executionId, market, resolved);
    }

    @Override
    @Transactional
    public void stageAggregates(
            UUID executionId,
            MarketScope market,
            Instant observedAt,
            List<ItemAggregate> aggregates) {
        if (aggregates.size() > MAX_STAGE_BATCH_SIZE || observedAt == null) {
            throw new MarketPublicationValidationException("MARKET_AGGREGATE_BATCH_INVALID");
        }
        ensureStagingCapacity(executionId, aggregates.size());
        Map<Long, CatalogLookup.Item> items = resolveItems(
                aggregates.stream().map(ItemAggregate::canonicalItemId).collect(Collectors.toSet()));
        List<MarketPublicationRepository.ResolvedAggregate> resolved = aggregates.stream()
                .map(aggregate -> {
                    validateAggregate(aggregate);
                    return new MarketPublicationRepository.ResolvedAggregate(
                            requireItem(items, aggregate.canonicalItemId()).internalId(),
                            aggregate.minimumUnitPriceCopper(),
                            aggregate.listingWeightedMedianCopper(),
                            aggregate.quantityWeightedMedianCopper(),
                            aggregate.verifiedMaximumUnitPriceCopper(),
                            aggregate.listingCount(), aggregate.totalSupply(),
                            aggregate.supplyComplete(), aggregate.itemCoverageComplete(),
                            aggregate.medianMethod(), aggregate.provenance());
                })
                .toList();
        repository.stageAggregates(executionId, market, observedAt, resolved);
    }

    @Override
    @Transactional
    public PublicationResult publish(CurrentBatch batch) {
        if (batch.executionId() == null || batch.market() == null
                || batch.provider() == null || batch.provider().isBlank()
                || batch.provenance() == null || batch.provenance().isBlank()
                || batch.sourceObservedAt() == null || batch.retrievedAt() == null
                || batch.contentFingerprint() == null || batch.contentFingerprint().isBlank()
                || !batch.sourceComplete()
                || !batch.coverageComplete() && (!"TK".equals(batch.provider())
                        || batch.listingRecordsSupported()
                        || batch.sourceFingerprint() == null || batch.sourceItemCount() == null
                        || batch.mappedItemCount() == null)
                || batch.sourceObservedAt().isAfter(batch.retrievedAt())) {
            throw new MarketPublicationValidationException("MARKET_PUBLICATION_INVALID");
        }
        if (batch.sourceItemCount() != null || batch.mappedItemCount() != null
                || batch.sourceFingerprint() != null) {
            if (!"TK".equals(batch.provider()) || batch.listingRecordsSupported()
                    || batch.sourceItemCount() == null || batch.mappedItemCount() == null
                    || batch.sourceFingerprint() == null || batch.sourceFingerprint().isBlank()
                    || batch.sourceItemCount() < 0 || batch.sourceItemCount() > maximumStageRows
                    || batch.mappedItemCount() < 0
                    || batch.sourceItemCount() > 0 && batch.mappedItemCount() == 0
                    || batch.mappedItemCount() > batch.sourceItemCount()
                    || batch.coverageComplete() != batch.mappedItemCount().equals(batch.sourceItemCount())
                    || repository.stagedRowCount(batch.executionId()) != batch.mappedItemCount()) {
                throw new MarketPublicationValidationException("MARKET_PUBLICATION_INVALID");
            }
        }
        try {
            return repository.publish(batch);
        } catch (OutOfOrderMarketDataException exception) {
            throw new MarketPublicationException(MarketPublicationException.Code.OUT_OF_ORDER);
        } catch (ConflictingMarketObservationException exception) {
            throw new MarketPublicationException(MarketPublicationException.Code.CONFLICT);
        }
    }

    @Override
    public java.util.Optional<CurrentPublicationMetadata> currentPublication(MarketScope market) {
        return repository.currentPublication(market);
    }

    @Override
    @Transactional
    public void discardStaging(UUID executionId) {
        repository.discardStaging(executionId);
    }

    @Override
    @Transactional
    public int publish(Batch batch) {
        if (batch.market() == null || batch.provider() == null || batch.provider().isBlank()
                || batch.retrievedAt() == null || batch.retainFrom() == null
                || batch.retainFrom().isAfter(batch.retrievedAt())) {
            throw new MarketPublicationValidationException("MARKET_HISTORY_BATCH_INVALID");
        }
        Set<String> seen = new HashSet<>();
        Map<Long, CatalogLookup.Item> items = resolveItems(
                batch.observations().stream()
                        .map(Observation::canonicalItemId)
                        .collect(Collectors.toSet()));
        List<MarketPublicationRepository.ResolvedObservation> resolved = batch.observations().stream()
                .filter(observation -> !observation.observedAt().isBefore(batch.retainFrom()))
                .map(observation -> {
                    validateObservation(observation, batch);
                    String key = observation.canonicalItemId() + "|" + observation.observedAt();
                    if (!seen.add(key)) {
                        throw new MarketPublicationValidationException(
                                "MARKET_HISTORY_DUPLICATE_OBSERVATION");
                    }
                    return new MarketPublicationRepository.ResolvedObservation(
                            requireItem(items, observation.canonicalItemId()).internalId(),
                            observation.observedAt(), observation.minimumUnitPriceCopper(),
                            observation.listingWeightedMedianCopper(),
                            observation.quantityWeightedMedianCopper(),
                            observation.verifiedMaximumUnitPriceCopper(),
                            observation.listingCount(), observation.totalSupply(),
                            observation.supplyComplete(), observation.medianMethod(),
                            observation.provenance());
                })
                .toList();
        return repository.publishHistory(batch, resolved);
    }

    private Map<Long, CatalogLookup.Item> resolveItems(Set<Long> canonicalIds) {
        Map<Long, CatalogLookup.Item> items = catalog.findByCanonicalIds(canonicalIds);
        if (items.size() != canonicalIds.size()) {
            throw new MarketPublicationValidationException("MARKET_ITEM_MAPPING_MISSING");
        }
        return items;
    }

    private void ensureStagingCapacity(UUID executionId, int incomingRows) {
        if (incomingRows > maximumStageRows - repository.stagedRowCount(executionId)) {
            throw new MarketPublicationValidationException("MARKET_STAGE_ROW_LIMIT");
        }
    }

    private static CatalogLookup.Item requireItem(
            Map<Long, CatalogLookup.Item> items, long canonicalId) {
        CatalogLookup.Item item = items.get(canonicalId);
        if (item == null) {
            throw new MarketPublicationValidationException("MARKET_ITEM_MAPPING_MISSING");
        }
        return item;
    }

    private static void validateAggregate(ItemAggregate aggregate) {
        if (aggregate.canonicalItemId() <= 0
                || hasNegative(aggregate.minimumUnitPriceCopper(),
                        aggregate.listingWeightedMedianCopper(),
                        aggregate.quantityWeightedMedianCopper(),
                        aggregate.verifiedMaximumUnitPriceCopper(),
                        aggregate.listingCount(), aggregate.totalSupply())
                || aggregate.supplyComplete() != (aggregate.totalSupply() != null)
                || aggregate.medianMethod() == null || aggregate.medianMethod().isBlank()
                || aggregate.provenance() == null || aggregate.provenance().isBlank()) {
            throw new MarketPublicationValidationException("MARKET_AGGREGATE_INVALID");
        }
    }

    private static void validateObservation(Observation observation, Batch batch) {
        if (observation.observedAt() == null || observation.observedAt().isAfter(batch.retrievedAt())
                || hasNegative(observation.minimumUnitPriceCopper(),
                        observation.listingWeightedMedianCopper(),
                        observation.quantityWeightedMedianCopper(),
                        observation.verifiedMaximumUnitPriceCopper(),
                        observation.listingCount(), observation.totalSupply())
                || observation.supplyComplete() != (observation.totalSupply() != null)
                || observation.medianMethod() == null || observation.medianMethod().isBlank()
                || observation.provenance() == null || observation.provenance().isBlank()) {
            throw new MarketPublicationValidationException("MARKET_HISTORY_OBSERVATION_INVALID");
        }
    }

    private static boolean hasNegative(Long... values) {
        for (Long value : values) {
            if (value != null && value < 0) {
                return true;
            }
        }
        return false;
    }
}
