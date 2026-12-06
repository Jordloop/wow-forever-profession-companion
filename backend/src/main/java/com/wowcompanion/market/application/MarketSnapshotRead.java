package com.wowcompanion.market.application;

import java.util.Map;
import java.util.Optional;

public interface MarketSnapshotRead {
    MarketScope marketScope();

    Optional<Map<String, Object>> publishedSnapshot(long canonicalItemId);

    Map<String, Object> currentCoverage();
}
