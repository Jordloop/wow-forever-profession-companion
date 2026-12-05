package com.wowcompanion.market.application;

public interface MarketHistoryLoader {
    void ensureHistory(long canonicalItemId, MarketScope market);
}
