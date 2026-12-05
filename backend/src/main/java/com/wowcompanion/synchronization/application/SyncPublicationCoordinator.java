package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.catalog.application.CatalogIdentityMapping;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.shared.domain.SyncCoverage;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SyncPublicationCoordinator {
    private final CatalogPublication catalog;
    private final CatalogIdentityMapping identityMapping;
    private final ProfessionReferencePublication reference;
    private final MarketCurrentPublicationPort currentMarket;
    private final MarketHistoryPublication marketHistory;
    private final SyncRepository repository;
    private final Clock clock;

    public SyncPublicationCoordinator(
            CatalogPublication catalog,
            CatalogIdentityMapping identityMapping,
            ProfessionReferencePublication reference,
            MarketCurrentPublicationPort currentMarket,
            MarketHistoryPublication marketHistory,
            SyncRepository repository,
            Clock clock) {
        this.catalog = catalog;
        this.identityMapping = identityMapping;
        this.reference = reference;
        this.currentMarket = currentMarket;
        this.marketHistory = marketHistory;
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public void publishCatalog(
            UUID executionId,
            NormalizedBatch.CatalogBatch batch,
            String fingerprint,
            Instant nextEligibleAt) {
        repository.updateCoverage(executionId, batch.coverage());
        catalog.publish(new CatalogPublication.Batch(
                batch.provider(),
                batch.sourceObservedAt(),
                batch.retrievedAt(),
                batch.items(),
                batch.coverage()));
        finishSuccess(executionId, batch, fingerprint, batch.cached(), clock.instant(), nextEligibleAt);
    }

    @Transactional
    public void publishProfessionReference(
            UUID executionId,
            NormalizedBatch.ProfessionReferenceBatch batch,
            String fingerprint,
            Instant nextEligibleAt) {
        if (!batch.relatedCatalogItems().isEmpty()) {
            catalog.publish(new CatalogPublication.Batch(
                    batch.provider(),
                    batch.sourceObservedAt(),
                    batch.retrievedAt(),
                    batch.relatedCatalogItems()));
        }
        Set<String> completedRecipeScopes = batch.completedScopes().stream()
                .filter(scope -> scope.endsWith(":recipes"))
                .collect(Collectors.toUnmodifiableSet());
        if (!batch.recipes().isEmpty() && completedRecipeScopes.isEmpty()) {
            throw new IllegalArgumentException(
                    "Profession recipes require a completed recipe scope.");
        }
        int excludedRecipes = completedRecipeScopes.isEmpty()
                ? 0
                : catalog.publishRecipes(
                        batch.provider(),
                        batch.sourceObservedAt(),
                        batch.retrievedAt(),
                        batch.recipes(),
                        completedRecipeScopes);
        int excludedReferences = reference.publish(new ProfessionReferencePublication.Batch(
                executionId,
                batch.provider(),
                batch.sourceObservedAt(),
                batch.retrievedAt(),
                batch.records(),
                batch.completedScopes()));
        SyncCoverage coverage = batch.coverage();
        long excludedAtPublication = (long) excludedRecipes + excludedReferences;
        if (excludedAtPublication > 0) {
            coverage = new SyncCoverage(
                    coverage.transportRecords(),
                    coverage.rightsClearedRecords(),
                    Math.max(0, coverage.usableRecords() - excludedAtPublication),
                    coverage.excludedRightsRecords(),
                    coverage.excludedContractRecords() + excludedAtPublication);
        }
        repository.updateCoverage(executionId, coverage);
        finishSuccess(executionId, batch, fingerprint, batch.cached(), clock.instant(), nextEligibleAt);
    }

    @Transactional
    public MarketCurrentPublicationPort.PublicationResult publishCurrentMarket(
            UUID executionId,
            NormalizedBatch.CurrentMarketBatch batch,
            String fingerprint,
            Instant nextEligibleAt) {
        var coverage = batch.mappingCoverage();
        if (coverage != null) {
            for (var mapping : coverage.automaticMappings()) {
                identityMapping.confirmTkIdentity(mapping.providerItemId(), mapping.canonicalItemId());
            }
        }
        MarketCurrentPublicationPort.PublicationResult result = currentMarket.publish(
                new MarketCurrentPublicationPort.CurrentBatch(
                        executionId,
                        new MarketScope(batch.market().region(), batch.market().ruleset(),
                                batch.market().faction()),
                        batch.provider(),
                        batch.provenance(),
                        batch.sourceObservedAt(),
                        batch.retrievedAt(),
                        fingerprint,
                        batch.cached(),
                        coverage == null ? batch.complete()
                                : coverage.mappedItems() == coverage.totalItems(),
                        batch.listingRecordsSupported(),
                        batch.complete(),
                        coverage == null ? null : coverage.sourceFingerprint(),
                        coverage == null ? null : coverage.totalItems(),
                        coverage == null ? null : coverage.mappedItems()));
        if (result.published()) {
            repository.finishSuccess(
                    executionId,
                    batch.sourceObservedAt(),
                    batch.retrievedAt(),
                    clock.instant(),
                    result.publishedAt(),
                    fingerprint,
                    batch.cached(),
                    nextEligibleAt);
        } else {
            currentMarket.discardStaging(executionId);
            repository.finishUnchanged(
                    executionId,
                    batch.sourceObservedAt(),
                    batch.retrievedAt(),
                    clock.instant(),
                    fingerprint,
                    batch.cached(),
                    nextEligibleAt);
        }
        return result;
    }

    @Transactional
    public int publishHistoricalMarket(
            UUID executionId,
            NormalizedBatch.HistoricalMarketBatch batch,
            String fingerprint,
            Instant retainFrom,
            Instant nextEligibleAt) {
        List<MarketHistoryPublication.Observation> observations = batch.observations().stream()
                .map(item -> new MarketHistoryPublication.Observation(
                        item.canonicalItemId(),
                        item.observedAt(),
                        item.minimumUnitPriceCopper(),
                        item.listingWeightedMedianCopper(),
                        item.quantityWeightedMedianCopper(),
                        item.verifiedMaximumUnitPriceCopper(),
                        item.listingCount(),
                        item.totalSupply(),
                        item.supplyComplete(),
                        item.medianMethod(),
                        item.provenance()))
                .toList();
        int publishedCount = marketHistory.publish(new MarketHistoryPublication.Batch(
                new MarketScope(batch.market().region(), batch.market().ruleset(),
                        batch.market().faction()),
                batch.provider(),
                batch.retrievedAt(),
                observations,
                retainFrom));
        if (publishedCount == 0) {
            throw new IllegalStateException("Historical market publication wrote no observations.");
        }
        finishSuccess(executionId, batch, fingerprint, batch.cached(), clock.instant(), nextEligibleAt);
        return publishedCount;
    }

    private void finishSuccess(
            UUID executionId,
            NormalizedBatch batch,
            String fingerprint,
            boolean cached,
            Instant publishedAt,
            Instant nextEligibleAt) {
        repository.finishSuccess(
                executionId,
                batch.sourceObservedAt(),
                batch.retrievedAt(),
                clock.instant(),
                publishedAt,
                fingerprint,
                cached,
                nextEligibleAt);
    }
}
