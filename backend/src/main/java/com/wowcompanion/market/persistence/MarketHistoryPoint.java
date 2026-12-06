package com.wowcompanion.market.persistence;

import java.time.Instant;

public record MarketHistoryPoint(
        long internalItemId,
        Instant observedAt,
        Long minimumCopper,
        Long quantityWeightedMedianCopper) {}
