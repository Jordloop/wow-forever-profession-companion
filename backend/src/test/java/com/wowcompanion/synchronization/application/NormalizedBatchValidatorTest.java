package com.wowcompanion.synchronization.application;

import java.time.Instant;
import java.util.List;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NormalizedBatchValidatorTest {
    private final NormalizedBatchValidator validator =
            new NormalizedBatchValidator(100000, 33554432);

    @Test
    void acceptsCompleteEmptyListingSnapshotAsAnExplicitGeneration() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        MarketIdentity market = new MarketIdentity("US", "Normal", "Alliance");
        NormalizedBatch.CurrentMarketBatch input = currentBatch(
                market, true, true, List.of(), List.of());

        NormalizedBatch.CurrentMarketBatch result = (NormalizedBatch.CurrentMarketBatch)
                validator.validate(
                        SyncWorkflow.CURRENT_MARKET,
                        "provider",
                        new SyncRequest(market.key(), market.key(), "execution", "correlation"),
                        input,
                        now);

        assertTrue(result.listingRecordsSupported());
        assertTrue(result.aggregates().isEmpty());
    }

    @Test
    void allowsVerifiedAggregateMaximumWithoutIndividualListings() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        MarketIdentity market = new MarketIdentity("US", "Normal", "Alliance");
        NormalizedBatch.MarketAggregate aggregate = new NormalizedBatch.MarketAggregate(
                2770, 100L, 200L, 150L, 500L, 3L, 8L, true, true, "VERIFIED", "source");

        NormalizedBatch.CurrentMarketBatch result = (NormalizedBatch.CurrentMarketBatch)
                validator.validate(
                        SyncWorkflow.CURRENT_MARKET,
                        "provider",
                        new SyncRequest(market.key(), market.key(), "execution", "correlation"),
                        currentBatch(market, false, true, List.of(), List.of(aggregate)),
                        now);

        assertEquals(500L, result.aggregates().getFirst().verifiedMaximumUnitPriceCopper());
    }

    @Test
    void rejectsAggregateMaximumWhenProviderDidNotVerifyIt() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        MarketIdentity market = new MarketIdentity("US", "Normal", "Alliance");
        NormalizedBatch.MarketAggregate aggregate = new NormalizedBatch.MarketAggregate(
                2770, 100L, 200L, null, 500L, 3L, null, false, true, "VERIFIED", "source");

        SyncProviderException exception = assertThrows(
                SyncProviderException.class,
                () -> validator.validate(
                        SyncWorkflow.CURRENT_MARKET,
                        "provider",
                        new SyncRequest(market.key(), market.key(), "execution", "correlation"),
                        currentBatch(market, false, false, List.of(), List.of(aggregate)),
                        now));

        assertEquals(FailureClassification.INVALID_DATA, exception.classification());
    }

    @Test
    void rejectsBatchesThatExceedConfiguredRecordOrEstimatedByteLimits() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        MarketIdentity market = new MarketIdentity("US", "Normal", "Alliance");
        NormalizedBatchValidator recordLimited = new NormalizedBatchValidator(1, 100000);
        NormalizedBatch.CurrentMarketBatch oversized = currentBatch(
                market,
                true,
                false,
                List.of(listing("one", 100, 1L), listing("two", 200, 1L)),
                List.of());

        SyncProviderException recordLimit = assertThrows(
                SyncProviderException.class,
                () -> recordLimited.validate(
                        SyncWorkflow.CURRENT_MARKET,
                        "provider",
                        new SyncRequest(market.key(), market.key(), "execution", "correlation"),
                        oversized,
                        now));
        assertEquals("PROVIDER_BATCH_RESOURCE_LIMIT", recordLimit.code());

        NormalizedBatchValidator byteLimited = new NormalizedBatchValidator(10, 128);
        NormalizedBatch.CatalogBatch catalog = new NormalizedBatch.CatalogBatch(
                "provider",
                "source",
                now.minusSeconds(60),
                now.minusSeconds(30),
                true,
                false,
                List.of(new CatalogPublication.Item(
                        2770, "item-2770", "Copper Ore", 1L, "UNVERIFIED", "source")));
        SyncProviderException byteLimit = assertThrows(
                SyncProviderException.class,
                () -> byteLimited.validate(
                        SyncWorkflow.CATALOG,
                        "provider",
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        catalog,
                        now));
        assertEquals("PROVIDER_BATCH_RESOURCE_LIMIT", byteLimit.code());
    }

    private static NormalizedBatch.MarketListing listing(String id, long price, Long quantity) {
        return new NormalizedBatch.MarketListing(2770, id, price, quantity, null, "source");
    }

    private static NormalizedBatch.CurrentMarketBatch currentBatch(
            MarketIdentity market,
            boolean listingRecordsSupported,
            boolean maximumPriceVerified,
            List<NormalizedBatch.MarketListing> listings,
            List<NormalizedBatch.MarketAggregate> aggregates) {
        Instant observedAt = Instant.parse("2026-01-01T11:00:00Z");
        Instant retrievedAt = Instant.parse("2026-01-01T11:30:00Z");
        return new NormalizedBatch.CurrentMarketBatch(
                "provider", "source", observedAt, retrievedAt, true, false, market,
                listingRecordsSupported, maximumPriceVerified, listings, aggregates);
    }
}
