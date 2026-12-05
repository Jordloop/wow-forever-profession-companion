package com.wowcompanion.market.persistence;

import java.util.List;
import java.util.Optional;
import java.time.Instant;
import java.util.UUID;

import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.MarketScope;

public interface MarketPublicationRepository {
    record ResolvedListing(
            long itemId,
            String provider,
            String providerListingId,
            long unitPriceCopper,
            Long availableQuantity,
            String timeLeft,
            String provenance) {}

    record ResolvedAggregate(
            long itemId,
            Long minimumUnitPriceCopper,
            Long listingWeightedMedianCopper,
            Long quantityWeightedMedianCopper,
            Long verifiedMaximumUnitPriceCopper,
            Long listingCount,
            Long totalSupply,
            boolean supplyComplete,
            boolean itemCoverageComplete,
            String medianMethod,
            String provenance) {}

    record ResolvedObservation(
            long itemId,
            java.time.Instant observedAt,
            Long minimumUnitPriceCopper,
            Long listingWeightedMedianCopper,
            Long quantityWeightedMedianCopper,
            Long verifiedMaximumUnitPriceCopper,
            Long listingCount,
            Long totalSupply,
            boolean supplyComplete,
            String medianMethod,
            String provenance) {}

    void stageListings(UUID executionId, MarketScope market, List<ResolvedListing> listings);

    void stageAggregates(
            UUID executionId, MarketScope market, Instant observedAt, List<ResolvedAggregate> aggregates);

    long stagedRowCount(UUID executionId);

    MarketCurrentPublicationPort.PublicationResult publish(
            MarketCurrentPublicationPort.CurrentBatch batch);

    Optional<MarketCurrentPublicationPort.CurrentPublicationMetadata> currentPublication(
            MarketScope market);

    boolean currentTkIdentityAvailable(long canonicalItemId, MarketScope market);

    void discardStaging(UUID executionId);

    int publishHistory(MarketHistoryPublication.Batch batch, List<ResolvedObservation> observations);

    int cleanupTkHistory(Instant retainFrom, int limit);

    void enforceTkHistoryBudget();
}
