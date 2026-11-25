package com.wowcompanion.synchronization.domain;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketDataAggregatorTest {
    @Test
    void distinguishesListingWeightedAndQuantityWeightedStatistics() {
        List<NormalizedBatch.MarketListing> listings = List.of(
                listing("a", 100, 100L),
                listing("b", 1_000, 1L),
                listing("c", 2_000, 1L));

        NormalizedBatch.MarketAggregate aggregate =
                MarketDataAggregator.aggregate(listings, true, true, "verified-source").getFirst();

        assertEquals(100L, aggregate.minimumUnitPriceCopper());
        assertEquals(1_000L, aggregate.listingWeightedMedianCopper());
        assertEquals(100L, aggregate.quantityWeightedMedianCopper());
        assertEquals(2_000L, aggregate.verifiedMaximumUnitPriceCopper());
        assertEquals(3L, aggregate.listingCount());
        assertEquals(102L, aggregate.totalSupply());
        assertTrue(aggregate.supplyComplete());
    }

    @Test
    void doesNotInferMissingQuantityOrVerificationFromListingPrice() {
        List<NormalizedBatch.MarketListing> listings = List.of(
                listing("known", 100, 4L),
                listing("unknown", 500, null));

        NormalizedBatch.MarketAggregate aggregate =
                MarketDataAggregator.aggregate(listings, true, false, "source").getFirst();

        assertEquals(2L, aggregate.listingCount());
        assertNull(aggregate.totalSupply());
        assertNull(aggregate.quantityWeightedMedianCopper());
        assertFalse(aggregate.supplyComplete());
        assertNull(aggregate.verifiedMaximumUnitPriceCopper());
    }

    @Test
    void completeEmptyListingSnapshotHasNoPerItemAggregates() {
        assertTrue(MarketDataAggregator.aggregate(List.of(), true, true, "source").isEmpty());
    }

    private static NormalizedBatch.MarketListing listing(
            String id, long priceCopper, Long quantity) {
        return new NormalizedBatch.MarketListing(
                2770, id, priceCopper, quantity, null, "source");
    }
}
