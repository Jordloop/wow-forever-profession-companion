package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SyncPublicationCoordinator {
    private final CatalogPublication catalog;
    private final ProfessionReferencePublication reference;
    private final MarketCurrentPublicationPort currentMarket;
    private final MarketHistoryPublication marketHistory;
    private final SyncRepository repository;
    private final Clock clock;

    public SyncPublicationCoordinator(
            CatalogPublication catalog,
            ProfessionReferencePublication reference,
            MarketCurrentPublicationPort currentMarket,
            MarketHistoryPublication marketHistory,
            SyncRepository repository,
            Clock clock) {
        this.catalog = catalog;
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
        catalog.publish(new CatalogPublication.Batch(
                batch.provider(),
                batch.sourceObservedAt(),
                batch.retrievedAt(),
                batch.items().stream().map(item -> new CatalogPublication.Item(
                        item.canonicalId(),
                        item.providerItemId(),
                        item.name(),
                        item.vendorSellCopper(),
                        item.verificationStatus(),
                        item.provenance())).toList()));
        finishSuccess(executionId, batch, fingerprint, batch.cached(), clock.instant(), nextEligibleAt);
    }

    @Transactional
    public void publishProfessionReference(
            UUID executionId,
            NormalizedBatch.ProfessionReferenceBatch batch,
            String fingerprint,
            Instant nextEligibleAt) {
        reference.publish(new ProfessionReferencePublication.Batch(
                executionId,
                batch.provider(),
                batch.sourceObservedAt(),
                batch.retrievedAt(),
                batch.records().stream().map(item -> new ProfessionReferencePublication.Entry(
                        item.profession(),
                        item.subjectType(),
                        item.subjectKey(),
                        item.displayName(),
                        item.minimumSkill(),
                        item.rankCap(),
                        item.verificationStatus(),
                        item.provenance(),
                        item.contextKey(),
                        item.eligibilityStatus())).toList()));
        finishSuccess(executionId, batch, fingerprint, batch.cached(), clock.instant(), nextEligibleAt);
    }

    @Transactional
    public MarketCurrentPublicationPort.PublicationResult publishCurrentMarket(
            UUID executionId,
            NormalizedBatch.CurrentMarketBatch batch,
            String fingerprint,
            Instant nextEligibleAt) {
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
                        batch.complete(),
                        batch.listingRecordsSupported()));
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
