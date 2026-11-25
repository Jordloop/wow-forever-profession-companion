package com.wowcompanion.market.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Comparator;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.persistence.MarketRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MarketService {
    private final MarketRepository repository;
    private final CatalogLookup catalog;

    public MarketService(MarketRepository repository, CatalogLookup catalog) {
        this.repository = repository;
        this.catalog = catalog;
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
        Optional<Map<String, Object>> snapshot = repository.snapshot(internalId.get());
        if (snapshot.isEmpty()) {
            throw new ResourceNotFoundException("MARKET_UNAVAILABLE",
                    "No market snapshot is available for this item.");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", itemId);
        result.put("name", item.get().name());
        result.putAll(snapshot.get());
        return result;
    }

    public List<Map<String, Object>> history(long itemId) {
        return catalog.findInternalId(itemId)
                .map(repository::history)
                .orElseGet(List::of);
    }

    public List<Map<String, Object>> watchlist() {
        List<Map<String, Object>> rows = repository.watchlist();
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
            entry.put("minimumCopper", row.get("minimumCopper"));
            entry.put("medianCopper", row.get("medianCopper"));
            entry.put("observedAt", row.get("observedAt"));
            entry.put("retrievedAt", row.get("retrievedAt"));
            entry.put("provenance", row.get("provenance"));
            result.add(entry);
        }
        result.sort(Comparator.comparing(entry ->
                String.valueOf(entry.get("name"))));
        return result;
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
