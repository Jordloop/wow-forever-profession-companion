package com.wowcompanion.synchronization.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.shared.domain.SyncCoverage;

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

    record CatalogBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            List<CatalogPublication.Item> items,
            SyncCoverage coverage) implements NormalizedBatch {
        public CatalogBatch(
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                boolean complete,
                boolean cached,
                List<CatalogPublication.Item> items) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    items, SyncCoverage.unspecified(items.size()));
        }

        public CatalogBatch {
            Objects.requireNonNull(items);
            Objects.requireNonNull(coverage);
            items = List.copyOf(items);
        }
    }

    record ProfessionReferenceBatch(
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            boolean complete,
            boolean cached,
            List<ProfessionReferencePublication.Entry> records,
            List<CatalogPublication.Recipe> recipes,
            List<CatalogPublication.Item> relatedCatalogItems,
            java.util.Set<String> completedScopes,
            java.util.Map<String, String> incompleteScopes,
            SyncCoverage coverage) implements NormalizedBatch {
        public ProfessionReferenceBatch(
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                boolean complete,
                boolean cached,
                List<ProfessionReferencePublication.Entry> records) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    records, List.of(), List.of(), java.util.Set.of(), java.util.Map.of(),
                    SyncCoverage.unspecified(records.size()));
        }

        public ProfessionReferenceBatch(
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                boolean complete,
                boolean cached,
                List<ProfessionReferencePublication.Entry> records,
                SyncCoverage coverage) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    records, List.of(), List.of(), java.util.Set.of(), java.util.Map.of(), coverage);
        }

        public ProfessionReferenceBatch(
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                boolean complete,
                boolean cached,
                List<ProfessionReferencePublication.Entry> records,
                List<CatalogPublication.Recipe> recipes,
                List<CatalogPublication.Item> relatedCatalogItems,
                SyncCoverage coverage) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    records, recipes, relatedCatalogItems, java.util.Set.of(),
                    java.util.Map.of(), coverage);
        }

        public ProfessionReferenceBatch(
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                boolean complete,
                boolean cached,
                List<ProfessionReferencePublication.Entry> records,
                List<CatalogPublication.Recipe> recipes,
                List<CatalogPublication.Item> relatedCatalogItems,
                java.util.Set<String> completedScopes,
                SyncCoverage coverage) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    records, recipes, relatedCatalogItems, completedScopes,
                    java.util.Map.of(), coverage);
        }

        public ProfessionReferenceBatch {
            Objects.requireNonNull(records);
            Objects.requireNonNull(recipes);
            Objects.requireNonNull(relatedCatalogItems);
            Objects.requireNonNull(completedScopes);
            Objects.requireNonNull(incompleteScopes);
            Objects.requireNonNull(coverage);
            records = List.copyOf(records);
            recipes = List.copyOf(recipes);
            relatedCatalogItems = List.copyOf(relatedCatalogItems);
            completedScopes = java.util.Set.copyOf(completedScopes);
            incompleteScopes = java.util.Map.copyOf(incompleteScopes);
            if (complete != incompleteScopes.isEmpty()
                    || !complete && completedScopes.isEmpty()) {
                throw new IllegalArgumentException(
                        "Profession reference completeness must match its scope outcomes.");
            }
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

    record ProviderIdentity(long providerItemId, long canonicalItemId) {}

    record MarketMappingCoverage(
            long totalItems,
            long mappedItems,
            String sourceFingerprint,
            List<ProviderIdentity> automaticMappings) {
        public MarketMappingCoverage {
            Objects.requireNonNull(sourceFingerprint);
            automaticMappings = List.copyOf(automaticMappings);
        }
    }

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
            List<MarketAggregate> aggregates,
            MarketMappingCoverage mappingCoverage) implements NormalizedBatch {
        public CurrentMarketBatch(
                String provider, String provenance, Instant sourceObservedAt, Instant retrievedAt,
                boolean complete, boolean cached, MarketIdentity market,
                boolean listingRecordsSupported, boolean maximumPriceVerified,
                List<MarketListing> listings, List<MarketAggregate> aggregates) {
            this(provider, provenance, sourceObservedAt, retrievedAt, complete, cached,
                    market, listingRecordsSupported, maximumPriceVerified, listings, aggregates, null);
        }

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
