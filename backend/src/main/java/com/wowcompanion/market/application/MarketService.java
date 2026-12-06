package com.wowcompanion.market.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Comparator;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.persistence.MarketHistoryPoint;
import com.wowcompanion.market.persistence.MarketRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MarketService implements MarketSnapshotRead {
    private final MarketRepository repository;
    private final CatalogLookup catalog;
    private final MarketHistoryLoader historyLoader;
    private final MarketScope defaultMarket;

    public MarketService(
            MarketRepository repository,
            CatalogLookup catalog,
            MarketHistoryLoader historyLoader,
            @Value("${app.market.region:US}") String region,
            @Value("${app.market.ruleset:Normal}") String ruleset,
            @Value("${app.market.faction:Alliance}") String faction) {
        this.repository = repository;
        this.catalog = catalog;
        this.historyLoader = historyLoader;
        this.defaultMarket = new MarketScope(region, ruleset, faction);
    }

    public Map<String, Object> snapshot(long itemId) {
        Optional<CatalogLookup.Item> item = catalog.findByCanonicalId(itemId);
        if (item.isEmpty()) {
            throw new ResourceNotFoundException("MARKET_UNAVAILABLE",
                    "No market snapshot is available for this item.");
        }
        Optional<Long> internalId = catalog.findInternalId(itemId);
        if (internalId.isEmpty()) {
            throw new ResourceNotFoundException("MARKET_UNAVAILABLE",
                    "No market snapshot is available for this item.");
        }
        Optional<Map<String, Object>> snapshot = repository.snapshot(internalId.get(), defaultMarket);
        if (snapshot.isEmpty()) {
            throw new ResourceNotFoundException("MARKET_UNAVAILABLE",
                    "No market snapshot is available for this item.");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", itemId);
        result.put("name", item.get().name());
        result.put("sourceProvider", item.get().sourceProvider());
        result.putAll(snapshot.get());
        return result;
    }

    public Map<String, Object> currentCoverage() {
        return repository.currentCoverage(defaultMarket).orElse(null);
    }

    @Override
    public MarketScope marketScope() {
        return defaultMarket;
    }

    @Override
    public Optional<Map<String, Object>> publishedSnapshot(long canonicalItemId) {
        return catalog.findInternalId(canonicalItemId)
                .flatMap(id -> repository.snapshot(id, defaultMarket));
    }

    @Override
    public List<HistoricalMarketObservation> historyForAnalytics(
            Set<Long> canonicalItemIds, MarketScope market, Instant from, Instant until) {
        if (canonicalItemIds.isEmpty()) {
            return List.of();
        }
        Map<Long, CatalogLookup.Item> items = catalog.findByCanonicalIds(canonicalItemIds);
        Map<Long, Long> canonicalIdsByInternalId = new HashMap<>();
        items.values().forEach(item ->
                canonicalIdsByInternalId.put(item.internalId(), item.canonicalId()));
        if (canonicalIdsByInternalId.isEmpty()) {
            return List.of();
        }
        List<MarketHistoryPoint> points = repository.historyForAnalytics(
                canonicalIdsByInternalId.keySet(), market, from, until);
        return points.stream().map(point -> {
            Long canonicalItemId = canonicalIdsByInternalId.get(point.internalItemId());
            if (canonicalItemId == null) {
                throw new IllegalStateException("Historical data returned an unmapped item.");
            }
            return new HistoricalMarketObservation(
                    canonicalItemId, point.observedAt(), point.minimumCopper(),
                    point.quantityWeightedMedianCopper());
        }).toList();
    }

    public List<Map<String, Object>> history(long itemId) {
        historyLoader.ensureHistory(itemId, defaultMarket);
        List<Map<String, Object>> history = catalog.findInternalId(itemId)
                .map(internalId -> repository.history(internalId, defaultMarket))
                .orElseGet(List::of);
        return history;
    }

    public List<Map<String, Object>> watchlist() {
        List<Map<String, Object>> rows = repository.watchlist(defaultMarket);
        Set<Long> internalIds = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("internalItemId");
            if (id instanceof Number number) {
                internalIds.add(number.longValue());
            }

        }
        Map<Long, CatalogLookup.Item> items = catalog.findByInternalIds(internalIds);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("internalItemId");
            if (!(id instanceof Number number)) {
                continue;
            }
            CatalogLookup.Item item = items.get(number.longValue());
            if (item == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("itemId", item.canonicalId());
            entry.put("name", item.name());
            entry.put("itemSourceProvider", item.sourceProvider());
            entry.put("minimumCopper", row.get("minimumCopper"));
            entry.put("medianCopper", row.get("medianCopper"));
            entry.put("quantityWeightedMedianCopper", row.get("quantityWeightedMedianCopper"));
            entry.put("supply", row.get("supply"));
            entry.put("supplyComplete", row.get("supplyComplete"));
            entry.put("listingCount", row.get("listingCount"));
            entry.put("maximumCopper", row.get("maximumCopper"));
            entry.put("maximumVerified", row.get("maximumVerified"));
            entry.put("listingRecordsSupported", row.get("listingRecordsSupported"));
            entry.put("observedAt", row.get("observedAt"));
            entry.put("retrievedAt", row.get("retrievedAt"));
            entry.put("publishedAt", row.get("publishedAt"));
            entry.put("provenance", row.get("provenance"));
            result.add(entry);
        }
        result.sort(Comparator.comparing(entry ->
                String.valueOf(entry.get("name"))));
        return result;
    }

    public List<Map<String, Object>> listings(long itemId, int limit, int offset) {
        if (limit < 1 || limit > 200 || offset < 0) {
            throw new InvalidRequestException("MARKET_LISTING_PAGE_INVALID",
                    "The listing page is outside the allowed range.");
        }
        Optional<Long> internalId = catalog.findInternalId(itemId);
        if (internalId.isEmpty()) {
            throw new ResourceNotFoundException("MARKET_UNAVAILABLE",
                    "No market snapshot is available for this item.");
        }
        List<Map<String, Object>> listings =
                repository.listings(internalId.get(), defaultMarket, limit, offset);
        return listings;
    }

    @Transactional
    public Map<String, Object> addWatchlist(long itemId) {
        Optional<Long> internalId = catalog.findInternalId(itemId);
        if (internalId.isEmpty()) {
            throw new InvalidRequestException("ITEM_NOT_IN_CATALOG",
                    "The item is not in the supported catalog.");
        }
        repository.addWatchlist(internalId.get());
        return Map.of("itemId", itemId, "watched", true);
    }

    @Transactional
    public void removeWatchlist(long itemId) {
        catalog.findInternalId(itemId).ifPresent(repository::removeWatchlist);
    }

}
