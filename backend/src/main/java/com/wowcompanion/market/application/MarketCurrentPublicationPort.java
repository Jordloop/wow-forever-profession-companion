package com.wowcompanion.market.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MarketCurrentPublicationPort {
    record Listing(
            long canonicalItemId,
            String provider,
            String providerListingId,
            long unitPriceCopper,
            Long availableQuantity,
            String timeLeft,
            String provenance) {}

    record ItemAggregate(
            long canonicalItemId,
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

    record CurrentBatch(
            UUID executionId,
            MarketScope market,
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String contentFingerprint,
            boolean cached,
            boolean coverageComplete,
            boolean listingRecordsSupported,
            boolean sourceComplete,
            String sourceFingerprint,
            Long sourceItemCount,
            Long mappedItemCount) {
        public CurrentBatch(
                UUID executionId, MarketScope market, String provider, String provenance,
                Instant sourceObservedAt, Instant retrievedAt, String contentFingerprint,
                boolean cached, boolean coverageComplete, boolean listingRecordsSupported) {
            this(executionId, market, provider, provenance, sourceObservedAt, retrievedAt,
                    contentFingerprint, cached, coverageComplete, listingRecordsSupported,
                    coverageComplete, null, null, null);
        }
    }

    record PublicationResult(
            UUID publicationId, Instant publishedAt, boolean contentChanged, boolean published) {}

    record CurrentPublicationMetadata(
            UUID publicationId,
            Instant observedAt,
            Instant retrievedAt,
            Instant publishedAt,
            String contentFingerprint,
            String sourceFingerprint) {
        public CurrentPublicationMetadata(UUID publicationId, Instant observedAt, Instant retrievedAt,
                Instant publishedAt, String contentFingerprint) {
            this(publicationId, observedAt, retrievedAt, publishedAt, contentFingerprint, null);
        }
    }

    void stageListings(UUID executionId, MarketScope market, List<Listing> listings);

    void stageAggregates(
            UUID executionId, MarketScope market, Instant observedAt, List<ItemAggregate> aggregates);

    PublicationResult publish(CurrentBatch batch);

    Optional<CurrentPublicationMetadata> currentPublication(MarketScope market);

    boolean currentTkIdentityAvailable(long canonicalItemId, MarketScope market);

    void discardStaging(UUID executionId);
}
