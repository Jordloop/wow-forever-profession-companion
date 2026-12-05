package com.wowcompanion.market.application;

import java.time.Instant;
import java.util.List;

public interface MarketHistoryPublication {
    record Observation(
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

    record Batch(
            MarketScope market,
            String provider,
            Instant retrievedAt,
            List<Observation> observations,
            Instant retainFrom) {
        public Batch {
            observations = List.copyOf(observations);
        }
    }

    int publish(Batch batch);

    void cleanupTkHistory();
}
