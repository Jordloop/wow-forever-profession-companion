package com.wowcompanion.market.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface MarketRepository {
    Optional<Map<String, Object>> snapshot(long internalItemId);

    List<Map<String, Object>> history(long internalItemId);

    List<Map<String, Object>> watchlist();

    boolean addWatchlist(long internalItemId);

    void removeWatchlist(long internalItemId);
}
