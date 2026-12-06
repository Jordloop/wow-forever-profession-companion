package com.wowcompanion.market.application;

import java.time.Instant;

public record HistoricalMarketObservation(
        long canonicalItemId,
        Instant observedAt,
        Long minimumCopper,
        Long quantityWeightedMedianCopper) {}
