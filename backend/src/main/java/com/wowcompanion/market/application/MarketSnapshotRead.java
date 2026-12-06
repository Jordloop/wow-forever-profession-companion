package com.wowcompanion.market.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface MarketSnapshotRead {
    MarketScope marketScope();

    Optional<Map<String, Object>> publishedSnapshot(long canonicalItemId);

    List<HistoricalMarketObservation> historyForAnalytics(
            Set<Long> canonicalItemIds, MarketScope market, Instant from, Instant until);

    Map<String, Object> currentCoverage();
}
