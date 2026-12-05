package com.wowcompanion.synchronization.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.MarketDataAggregator;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.foreverdb.ForeverDbRightsPolicy;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class NormalizedBatchValidator {
    private static final Set<String> FOREVERDB_REFERENCE_SCOPES = Set.of(
            "Mining:training", "Mining:recipes", "Mining:gathering",
            "Herbalism:training", "Herbalism:recipes", "Herbalism:gathering");

    private final int maximumRecords;
    private final long maximumEstimatedBytes;

    public NormalizedBatchValidator(
            @Value("${app.synchronization.batch.maximum-records:100000}") int maximumRecords,
            @Value("${app.synchronization.batch.maximum-estimated-bytes:33554432}")
                    long maximumEstimatedBytes) {
        if (maximumRecords < 1 || maximumEstimatedBytes < 1) {
            throw new IllegalArgumentException("Synchronization batch limits must be positive.");
        }
        this.maximumRecords = maximumRecords;
        this.maximumEstimatedBytes = maximumEstimatedBytes;
    }

    public NormalizedBatch validate(
            SyncWorkflow workflow,
            String expectedProvider,
            SyncRequest request,
            NormalizedBatch batch,
            Instant now) {
        if (batch == null || !expectedProvider.equals(batch.provider())
                || !nonBlank(batch.provenance())
                || batch.sourceObservedAt() == null
                    && !allowsUnknownObservationTime(workflow, batch.provider())
                || batch.retrievedAt() == null
                || batch.sourceObservedAt() != null
                    && batch.sourceObservedAt().isAfter(batch.retrievedAt())
                || batch.retrievedAt().isAfter(now)) {
            throw invalid("PROVIDER_BATCH_METADATA_INVALID");
        }
        boolean partialForeverDbReference = batch
                instanceof NormalizedBatch.ProfessionReferenceBatch reference
                && "FOREVERDB".equals(reference.provider())
                && !reference.completedScopes().isEmpty()
                && !reference.incompleteScopes().isEmpty();
        if (!batch.complete() && !partialForeverDbReference) {
            throw invalid("PROVIDER_DATASET_INCOMPLETE");
        }
        validateBatchBounds(batch);

        return switch (workflow) {
            case CATALOG -> validateCatalog(batch);
            case PROFESSION_REFERENCE -> validateReference(batch);
            case CURRENT_MARKET -> validateCurrentMarket(request, batch);
            case HISTORICAL_MARKET -> validateHistoricalMarket(request, batch);
        };
    }

    private void validateBatchBounds(NormalizedBatch batch) {
        long recordCount = recordCount(batch);
        if (recordCount > maximumRecords
                || batch instanceof NormalizedBatch.CurrentMarketBatch current
                    && current.mappingCoverage() != null
                    && current.mappingCoverage().totalItems() > maximumRecords) {
            throw invalid("PROVIDER_BATCH_RESOURCE_LIMIT");
        }
        long estimatedBytes = 96;
        estimatedBytes = addText(estimatedBytes, batch.provider(), 32);
        estimatedBytes = addText(estimatedBytes, batch.provenance(), 64);
        if (batch instanceof NormalizedBatch.CatalogBatch catalog) {
            for (CatalogPublication.Item item : catalog.items()) {
                estimatedBytes = addText(estimatedBytes, item.providerItemId(), 128);
                estimatedBytes = addText(estimatedBytes, item.name(), 160);
                estimatedBytes = addText(estimatedBytes, item.verificationStatus(), 32);
                estimatedBytes = addText(estimatedBytes, item.provenance(), 64);
                for (var source : item.sources()) {
                    estimatedBytes = addText(estimatedBytes, source.key(), 128);
                    estimatedBytes = addText(estimatedBytes, source.licence(), 128);
                    estimatedBytes = addText(estimatedBytes, source.label(), 256);
                    estimatedBytes = addText(estimatedBytes, source.url(), 2048);
                }
                estimatedBytes = addBytes(estimatedBytes, 32);
            }
        } else if (batch instanceof NormalizedBatch.ProfessionReferenceBatch reference) {
            for (ProfessionReferencePublication.Entry item : reference.records()) {
                estimatedBytes = addText(estimatedBytes, item.profession(), 32);
                estimatedBytes = addText(estimatedBytes, item.subjectType(), 32);
                estimatedBytes = addText(estimatedBytes, item.subjectKey(), 64);
                estimatedBytes = addText(estimatedBytes, item.displayName(), 160);
                estimatedBytes = addText(estimatedBytes, item.verificationStatus(), 32);
                estimatedBytes = addText(estimatedBytes, item.provenance(), 64);
                for (var source : item.sources()) {
                    estimatedBytes = addText(estimatedBytes, source.key(), 128);
                    estimatedBytes = addText(estimatedBytes, source.licence(), 128);
                    estimatedBytes = addText(estimatedBytes, source.label(), 256);
                    estimatedBytes = addText(estimatedBytes, source.url(), 2048);
                }
                estimatedBytes = addBytes(estimatedBytes, 32);
            }
            for (CatalogPublication.Recipe recipe : reference.recipes()) {
                estimatedBytes = addText(estimatedBytes, recipe.providerRecipeId(), 128);
                estimatedBytes = addText(estimatedBytes, recipe.profession(), 32);
                estimatedBytes = addText(estimatedBytes, recipe.name(), 160);
                estimatedBytes = addText(estimatedBytes, recipe.outputProviderItemId(), 128);
                estimatedBytes = addText(estimatedBytes, recipe.sourceClassification(), 32);
                estimatedBytes = addText(estimatedBytes, recipe.verificationStatus(), 32);
                estimatedBytes = addText(estimatedBytes, recipe.provenance(), 64);
                for (String requirement : recipe.trainingRequirements()) {
                    estimatedBytes = addText(estimatedBytes, requirement, 256);
                }
                for (var source : recipe.sources()) {
                    estimatedBytes = addText(estimatedBytes, source.key(), 128);
                    estimatedBytes = addText(estimatedBytes, source.licence(), 128);
                    estimatedBytes = addText(estimatedBytes, source.label(), 256);
                    estimatedBytes = addText(estimatedBytes, source.url(), 2048);
                }
                for (CatalogPublication.RecipeMaterial material : recipe.materials()) {
                    estimatedBytes = addText(estimatedBytes, material.providerItemId(), 128);
                    estimatedBytes = addBytes(estimatedBytes, 8);
                }
                estimatedBytes = addBytes(estimatedBytes, 64);
            }
            for (CatalogPublication.Item item : reference.relatedCatalogItems()) {
                estimatedBytes = addText(estimatedBytes, item.providerItemId(), 128);
                estimatedBytes = addText(estimatedBytes, item.name(), 160);
                estimatedBytes = addText(estimatedBytes, item.provenance(), 64);
                for (var source : item.sources()) {
                    estimatedBytes = addText(estimatedBytes, source.key(), 128);
                    estimatedBytes = addText(estimatedBytes, source.licence(), 128);
                    estimatedBytes = addText(estimatedBytes, source.label(), 256);
                    estimatedBytes = addText(estimatedBytes, source.url(), 2048);
                }
                estimatedBytes = addBytes(estimatedBytes, 32);
            }
        } else if (batch instanceof NormalizedBatch.CurrentMarketBatch current) {
            estimatedBytes = addText(estimatedBytes, current.market().key(), 128);
            for (NormalizedBatch.MarketListing listing : current.listings()) {
                estimatedBytes = addText(estimatedBytes, listing.providerListingId(), 128);
                estimatedBytes = addText(estimatedBytes, listing.timeLeft(), 32);
                estimatedBytes = addText(estimatedBytes, listing.provenance(), 64);
                estimatedBytes = addBytes(estimatedBytes, 32);
            }
            for (NormalizedBatch.MarketAggregate aggregate : current.aggregates()) {
                estimatedBytes = addText(estimatedBytes, aggregate.medianMethod(), 80);
                estimatedBytes = addText(estimatedBytes, aggregate.provenance(), 64);
                estimatedBytes = addBytes(estimatedBytes, 64);
            }
        } else if (batch instanceof NormalizedBatch.HistoricalMarketBatch history) {
            estimatedBytes = addText(estimatedBytes, history.market().key(), 128);
            for (NormalizedBatch.HistoricalObservation observation : history.observations()) {
                estimatedBytes = addText(estimatedBytes, observation.medianMethod(), 80);
                estimatedBytes = addText(estimatedBytes, observation.provenance(), 64);
                estimatedBytes = addBytes(estimatedBytes, 80);
            }
        }
    }

    private static long recordCount(NormalizedBatch batch) {
        if (batch instanceof NormalizedBatch.CatalogBatch catalog) {
            return catalog.items().size();
        }
        if (batch instanceof NormalizedBatch.ProfessionReferenceBatch reference) {
            return (long) reference.records().size()
                    + reference.recipes().size()
                    + reference.relatedCatalogItems().size()
                    + reference.recipes().stream()
                            .mapToLong(recipe -> recipe.materials().size())
                            .sum();
        }
        if (batch instanceof NormalizedBatch.CurrentMarketBatch current) {
            return (long) current.listings().size() + current.aggregates().size();
        }
        if (batch instanceof NormalizedBatch.HistoricalMarketBatch history) {
            return history.observations().size();
        }
        throw invalid("PROVIDER_BATCH_RESOURCE_LIMIT");
    }

    private long addText(long total, String value, int maximumLength) {
        if (value == null) {
            return total;
        }
        if (value.length() > maximumLength) {
            throw invalid("PROVIDER_BATCH_RESOURCE_LIMIT");
        }
        return addBytes(total, value.getBytes(StandardCharsets.UTF_8).length);
    }

    private long addBytes(long total, long amount) {
        if (amount > maximumEstimatedBytes - total) {
            throw invalid("PROVIDER_BATCH_RESOURCE_LIMIT");
        }
        return total + amount;
    }

    private static NormalizedBatch validateCatalog(NormalizedBatch batch) {
        if (!(batch instanceof NormalizedBatch.CatalogBatch catalog)
                || catalog.items().isEmpty()
                    && !"FOREVERDB".equals(catalog.provider())) {
            throw invalid("CATALOG_BATCH_INVALID");
        }
        Set<Long> ids = new HashSet<>();
        Set<String> providerIds = new HashSet<>();
        for (CatalogPublication.Item item : catalog.items()) {
            if (item.canonicalId() != null
                    && (item.canonicalId() <= 0 || !ids.add(item.canonicalId()))
                    || item.canonicalId() == null && !"FOREVERDB".equals(catalog.provider())
                    || !nonBlank(item.providerItemId())
                    || !providerIds.add(item.providerItemId()) || !nonBlank(item.name())
                    || item.vendorSellCopper() != null
                        && (item.vendorSellCopper() < 0
                                || item.vendorSellCopper() > Integer.MAX_VALUE)
                    || !nonBlank(item.verificationStatus()) || !nonBlank(item.provenance())
                    || "FOREVERDB".equals(catalog.provider())
                        && (item.canonicalId() != null
                                || !ForeverDbRightsPolicy.reusableSources(item.sources()))) {
                throw invalid("CATALOG_ITEM_INVALID");
            }
        }
        return catalog;
    }

    private static NormalizedBatch validateReference(NormalizedBatch batch) {
        if (!(batch instanceof NormalizedBatch.ProfessionReferenceBatch reference)
                || reference.records().isEmpty()
                    && !"FOREVERDB".equals(reference.provider())) {
            throw invalid("PROFESSION_REFERENCE_BATCH_INVALID");
        }
        if ("FOREVERDB".equals(reference.provider())
                && (reference.completedScopes().isEmpty()
                        || reference.completedScopes().stream().anyMatch(scope ->
                                !FOREVERDB_REFERENCE_SCOPES.contains(scope))
                        || reference.incompleteScopes().keySet().stream().anyMatch(scope ->
                                !FOREVERDB_REFERENCE_SCOPES.contains(scope))
                        || reference.incompleteScopes().values().stream().anyMatch(code ->
                                !nonBlank(code) || !code.matches("[A-Z0-9_]{1,64}"))
                        || reference.completedScopes().stream().anyMatch(
                                reference.incompleteScopes()::containsKey)
                        || !scopeOutcomes(reference).equals(FOREVERDB_REFERENCE_SCOPES)
                        || reference.complete() != reference.incompleteScopes().isEmpty())) {
            throw invalid("PROFESSION_REFERENCE_SCOPE_INVALID");
        }
        Set<String> keys = new HashSet<>();
        for (ProfessionReferencePublication.Entry item : reference.records()) {
            String key = item.profession() + "|" + item.subjectType() + "|" + item.subjectKey();
            String scopeType = "training".equals(item.subjectType()) ? "training" : "gathering";
            if (!keys.add(key) || !nonBlank(item.profession()) || !nonBlank(item.subjectType())
                    || !nonBlank(item.subjectKey()) || !nonBlank(item.displayName())
                    || item.minimumSkill() != null && item.minimumSkill() < 0
                    || item.rankCap() != null && item.rankCap() < 0
                    || "training".equals(item.subjectType())
                        && item.minimumSkill() != null && item.rankCap() != null
                        && item.rankCap() < item.minimumSkill()
                    || !nonBlank(item.verificationStatus()) || !nonBlank(item.provenance())) {
                throw invalid("PROFESSION_REFERENCE_ENTRY_INVALID");
            }
            if ("FOREVERDB".equals(reference.provider())
                    && (!reference.completedScopes().contains(item.profession() + ":" + scopeType)
                            || !ForeverDbRightsPolicy.reusableSources(item.sources()))) {
                throw invalid("PROFESSION_REFERENCE_SCOPE_INVALID");
            }
        }
        Set<String> recipeIds = new HashSet<>();
        for (CatalogPublication.Recipe recipe : reference.recipes()) {
            if (!nonBlank(recipe.providerRecipeId())
                    || !recipeIds.add(recipe.providerRecipeId())
                    || !Set.of("Mining", "Herbalism").contains(recipe.profession())
                    || !nonBlank(recipe.name())
                    || recipe.learnedSkill() != null && recipe.learnedSkill() < 0
                    || recipe.skillOrange() != null && recipe.skillOrange() < 0
                    || recipe.skillYellow() != null && recipe.skillYellow() < 0
                    || recipe.skillGreen() != null && recipe.skillGreen() < 0
                    || recipe.skillGrey() != null && recipe.skillGrey() < 0
                    || !nonBlank(recipe.outputProviderItemId())
                    || recipe.outputQuantityMin() == null || recipe.outputQuantityMin() < 1
                    || recipe.outputQuantityMax() == null
                    || recipe.outputQuantityMax() < recipe.outputQuantityMin()
                    || !nonBlank(recipe.sourceClassification())
                    || !Set.of("FOREVER_VERIFIED", "CLASSIC_FALLBACK", "PROVIDER_REPORTED")
                            .contains(recipe.sourceClassification())
                    || !nonBlank(recipe.verificationStatus())
                    || !nonBlank(recipe.provenance())
                    || "FOREVERDB".equals(reference.provider())
                        && (!reference.completedScopes().contains(recipe.profession() + ":recipes")
                                || !ForeverDbRightsPolicy.reusableSources(recipe.sources()))) {
                throw invalid("PROFESSION_RECIPE_INVALID");
            }
            Set<String> materialIds = new HashSet<>();
            for (CatalogPublication.RecipeMaterial material : recipe.materials()) {
                if (!nonBlank(material.providerItemId()) || material.quantity() < 1
                        || !materialIds.add(material.providerItemId())) {
                    throw invalid("PROFESSION_RECIPE_MATERIAL_INVALID");
                }
            }
        }
        Set<String> relatedItemIds = new HashSet<>();
        for (CatalogPublication.Item item : reference.relatedCatalogItems()) {
            if (!nonBlank(item.providerItemId()) || !relatedItemIds.add(item.providerItemId())
                    || !nonBlank(item.name())
                    || item.vendorSellCopper() != null
                        && (item.vendorSellCopper() < 0
                                || item.vendorSellCopper() > Integer.MAX_VALUE)
                    || "FOREVERDB".equals(reference.provider())
                        && (item.canonicalId() != null
                                || !ForeverDbRightsPolicy.reusableSources(item.sources()))) {
                throw invalid("PROFESSION_RELATED_ITEM_INVALID");
            }
        }
        return reference;
    }

    private static NormalizedBatch validateCurrentMarket(
            SyncRequest request, NormalizedBatch batch) {
        if (!(batch instanceof NormalizedBatch.CurrentMarketBatch current)
                || current.market() == null
                || !current.market().key().equals(request.datasetKey())) {
            throw invalid("CURRENT_MARKET_BATCH_SCOPE_INVALID");
        }
        var coverage = current.mappingCoverage();
        if (coverage != null && (!"TK".equals(current.provider())
                || current.listingRecordsSupported()
                || coverage.totalItems() < 0
                || coverage.mappedItems() != current.aggregates().size()
                || coverage.mappedItems() > coverage.totalItems()
                || coverage.totalItems() > 0 && coverage.mappedItems() == 0
                || !nonBlank(coverage.sourceFingerprint()))) {
            throw invalid("CURRENT_MARKET_MAPPING_COVERAGE_INVALID");
        }
        if (coverage != null) {
            Set<Long> aggregateIds = current.aggregates().stream()
                    .map(NormalizedBatch.MarketAggregate::canonicalItemId)
                    .collect(java.util.stream.Collectors.toSet());
            Set<Long> providerIds = new HashSet<>();
            Set<Long> canonicalIds = new HashSet<>();
            for (var mapping : coverage.automaticMappings()) {
                if (mapping.providerItemId() <= 0 || !aggregateIds.contains(mapping.canonicalItemId())
                        || !providerIds.add(mapping.providerItemId())
                        || !canonicalIds.add(mapping.canonicalItemId())) {
                    throw invalid("CURRENT_MARKET_MAPPING_COVERAGE_INVALID");
                }
            }
        }
        if (current.listingRecordsSupported()) {
            if (!current.aggregates().isEmpty()) {
                throw invalid("CURRENT_MARKET_DUPLICATE_AGGREGATION_SOURCE");
            }
            Set<String> listingIds = new HashSet<>();
            for (NormalizedBatch.MarketListing listing : current.listings()) {
                if (listing.canonicalItemId() <= 0 || listing.unitPriceCopper() < 0
                        || listing.availableQuantity() != null && listing.availableQuantity() <= 0
                        || !nonBlank(listing.provenance())
                        || listing.providerListingId() != null
                        && !listingIds.add(listing.providerListingId())) {
                    throw invalid("CURRENT_MARKET_LISTING_INVALID");
                }
            }
            if (current.maximumPriceVerified() && !current.complete()) {
                throw invalid("CURRENT_MARKET_MAXIMUM_NOT_VERIFIED");
            }
            List<NormalizedBatch.MarketAggregate> aggregates = MarketDataAggregator.aggregate(
                    current.listings(),
                    current.complete(),
                    current.maximumPriceVerified(),
                    current.provenance());
            return new NormalizedBatch.CurrentMarketBatch(
                    current.provider(),
                    current.provenance(),
                    current.sourceObservedAt(),
                    current.retrievedAt(),
                    current.complete(),
                    current.cached(),
                    current.market(),
                    true,
                    current.maximumPriceVerified(),
                    current.listings(),
                    aggregates);
        }
        if (!current.listings().isEmpty()) {
            throw invalid("CURRENT_MARKET_LISTINGS_UNSUPPORTED");
        }
        Set<Long> itemIds = new HashSet<>();
        for (NormalizedBatch.MarketAggregate aggregate : current.aggregates()) {
            validateAggregate(aggregate);
            if (!aggregate.itemCoverageComplete() || !itemIds.add(aggregate.canonicalItemId())
                    || aggregate.verifiedMaximumUnitPriceCopper() != null
                            && !current.maximumPriceVerified()) {
                throw invalid("CURRENT_MARKET_ITEM_AGGREGATE_INVALID");
            }
        }
        return current;
    }

    private static NormalizedBatch validateHistoricalMarket(
            SyncRequest request, NormalizedBatch batch) {
        if (!(batch instanceof NormalizedBatch.HistoricalMarketBatch history)
                || history.market() == null
                || !history.market().key().equals(request.datasetKey())
                || history.observations().isEmpty()) {
            throw invalid("HISTORICAL_MARKET_BATCH_INVALID");
        }
        Set<String> observations = new HashSet<>();
        for (NormalizedBatch.HistoricalObservation observation : history.observations()) {
            validateAggregate(new NormalizedBatch.MarketAggregate(
                    observation.canonicalItemId(),
                    observation.minimumUnitPriceCopper(),
                    observation.listingWeightedMedianCopper(),
                    observation.quantityWeightedMedianCopper(),
                    observation.verifiedMaximumUnitPriceCopper(),
                    observation.listingCount(),
                    observation.totalSupply(),
                    observation.supplyComplete(),
                    true,
                    observation.medianMethod(),
                    observation.provenance()));
            if (observation.observedAt() == null
                    || observation.observedAt().isAfter(history.sourceObservedAt())
                    || observation.observedAt().isAfter(history.retrievedAt())
                    || !observations.add(observation.canonicalItemId() + "|" + observation.observedAt())) {
                throw invalid("HISTORICAL_MARKET_OBSERVATION_INVALID");
            }
        }
        return history;
    }

    private static void validateAggregate(NormalizedBatch.MarketAggregate aggregate) {
        if (aggregate.canonicalItemId() <= 0
                || negative(aggregate.minimumUnitPriceCopper(),
                        aggregate.listingWeightedMedianCopper(),
                        aggregate.quantityWeightedMedianCopper(),
                        aggregate.verifiedMaximumUnitPriceCopper(),
                        aggregate.listingCount(),
                        aggregate.totalSupply())
                || aggregate.supplyComplete() != (aggregate.totalSupply() != null)
                || aggregate.quantityWeightedMedianCopper() != null && !aggregate.supplyComplete()
                || !nonBlank(aggregate.medianMethod()) || !nonBlank(aggregate.provenance())
                || aggregate.minimumUnitPriceCopper() != null
                        && aggregate.listingWeightedMedianCopper() != null
                        && aggregate.minimumUnitPriceCopper() > aggregate.listingWeightedMedianCopper()
                || aggregate.minimumUnitPriceCopper() != null
                        && aggregate.verifiedMaximumUnitPriceCopper() != null
                        && aggregate.minimumUnitPriceCopper() > aggregate.verifiedMaximumUnitPriceCopper()
                || aggregate.listingWeightedMedianCopper() != null
                        && aggregate.verifiedMaximumUnitPriceCopper() != null
                        && aggregate.listingWeightedMedianCopper() > aggregate.verifiedMaximumUnitPriceCopper()
                || aggregate.verifiedMaximumUnitPriceCopper() != null
                        && aggregate.minimumUnitPriceCopper() == null) {
            throw invalid("MARKET_AGGREGATE_INVALID");
        }
    }

    private static boolean negative(Long... values) {
        for (Long value : values) {
            if (value != null && value < 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static Set<String> scopeOutcomes(
            NormalizedBatch.ProfessionReferenceBatch reference) {
        Set<String> scopes = new HashSet<>(reference.completedScopes());
        scopes.addAll(reference.incompleteScopes().keySet());
        return scopes;
    }

    private static boolean allowsUnknownObservationTime(SyncWorkflow workflow, String provider) {
        return "FOREVERDB".equals(provider)
                && (workflow == SyncWorkflow.CATALOG
                        || workflow == SyncWorkflow.PROFESSION_REFERENCE);
    }

    private static SyncProviderException invalid(String code) {
        return new SyncProviderException(FailureClassification.INVALID_DATA, code, null);
    }
}
