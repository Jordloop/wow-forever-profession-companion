package com.wowcompanion.market.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.wowcompanion.market.application.MarketScope;

public interface MarketRepository {
    Optional<Map<String, Object>> currentCoverage(MarketScope market);

    Optional<Map<String, Object>> snapshot(long internalItemId, MarketScope market);

    List<Map<String, Object>> history(long internalItemId, MarketScope market);

    List<Map<String, Object>> listings(long internalItemId, MarketScope market, int limit, int offset);

    List<Map<String, Object>> watchlist(MarketScope market);

    boolean addWatchlist(long internalItemId);

    void removeWatchlist(long internalItemId);
}
