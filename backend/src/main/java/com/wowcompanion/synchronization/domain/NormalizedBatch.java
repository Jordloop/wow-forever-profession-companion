package com.wowcompanion.synchronization.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public sealed interface NormalizedBatch permits
        NormalizedBatch.CatalogBatch,
        NormalizedBatch.ProfessionReferenceBatch,
        NormalizedBatch.CurrentMarketBatch,
        NormalizedBatch.HistoricalMarketBatch {

    String provider();

    String provenance();

    Instant sourceObservedAt();

    Instant retrievedAt();

    boolean complete();

    boolean cached();

    record CatalogItem(
            long canonicalId,
            String providerItemId,
            String name,
            Long vendorSellCopper,
            String verificationStatus,
            String provenance) {}

    record CatalogBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            List<CatalogItem> items) implements NormalizedBatch {
        public CatalogBatch {
            Objects.requireNonNull(items);
            items = List.copyOf(items);
        }
    }

    record ProfessionReference(
            String profession,
            String subjectType,
            String subjectKey,
            String displayName,
            Integer minimumSkill,
            Integer rankCap,
            String verificationStatus,
            String provenance,
            String contextKey,
            String eligibilityStatus) {
        public ProfessionReference(
                String profession,
                String subjectType,
                String subjectKey,
                String displayName,
                Integer minimumSkill,
                Integer rankCap,
                String verificationStatus,
                String provenance) {
            this(profession, subjectType, subjectKey, displayName, minimumSkill, rankCap,
                    verificationStatus, provenance, "", null);
        }
    }

    record ProfessionReferenceBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            List<ProfessionReference> records) implements NormalizedBatch {
        public ProfessionReferenceBatch {
            Objects.requireNonNull(records);
            records = List.copyOf(records);
        }
    }

    record MarketListing(
            long canonicalItemId,
            String providerListingId,
            long unitPriceCopper,
            Long availableQuantity,
            String timeLeft,
            String provenance) {}

    record MarketAggregate(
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

    record CurrentMarketBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            MarketIdentity market,
            boolean listingRecordsSupported,
            boolean maximumPriceVerified,
            List<MarketListing> listings,
            List<MarketAggregate> aggregates) implements NormalizedBatch {
        public CurrentMarketBatch {
            Objects.requireNonNull(market);
            Objects.requireNonNull(listings);
            Objects.requireNonNull(aggregates);
            listings = List.copyOf(listings);
            aggregates = List.copyOf(aggregates);
        }
    }

    record HistoricalObservation(
            long canonicalItemId,
            Instant observedAt,
            Long minimumUnitPriceCopper,
            Long listingWeightedMedianCopper,
            Long quantityWeightedMedianCopper,
            Long verifiedMaximumUnitPriceCopper,
            Long listingCount,
            Long totalSupply,
            boolean supplyComplete,
            String medianMethod,
            String provenance) {}

    record HistoricalMarketBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            MarketIdentity market,
            List<HistoricalObservation> observations) implements NormalizedBatch {
        public HistoricalMarketBatch {
            Objects.requireNonNull(market);
            Objects.requireNonNull(observations);
            observations = List.copyOf(observations);
        }
    }
}
