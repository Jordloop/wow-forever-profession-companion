package com.wowcompanion.synchronization.provider.tk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogLookup;
import org.springframework.stereotype.Component;

@Component
public final class TkIdentityResolver {
    private static final int LOOKUP_BATCH_SIZE = 500;
    private final CatalogLookup catalog;

    public TkIdentityResolver(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    public Resolution resolve(List<ProviderItem> items) {
        Set<String> ids = new HashSet<>();
        for (ProviderItem item : items) {
            if (item.id() <= 0 || !ids.add(Long.toString(item.id()))) {
                throw new IllegalArgumentException("TK item identities must be positive and unique.");
            }
        }
        Map<String, CatalogLookup.Item> confirmed = lookup("TK", ids);
        Map<String, CatalogLookup.Item> candidates = lookup("FOREVERDB", ids);
        Map<Long, Integer> confirmedCounts = new HashMap<>();
        confirmed.values().forEach(item ->
                confirmedCounts.merge(item.canonicalId(), 1, Integer::sum));

        List<Entry> entries = new ArrayList<>(items.size());
        for (ProviderItem item : items) {
            String id = Long.toString(item.id());
            CatalogLookup.Item mapped = confirmed.get(id);
            CatalogLookup.Item candidate = candidates.get(id);
            if (mapped != null) {
                Status status = confirmedCounts.get(mapped.canonicalId()) > 1
                        ? Status.DUPLICATE_CANONICAL_IDENTITY
                        : candidate != null && candidate.canonicalId() != mapped.canonicalId()
                                ? Status.CONFIRMED_PROVIDER_DIFFERENCE
                        : namesDiffer(item.name(), mapped.name())
                                ? Status.CONFIRMED_NAME_CONFLICT : Status.CONFIRMED;
                entries.add(new Entry(item.id(), item.name(), mapped.canonicalId(),
                        mapped.name(), candidate == null ? null : candidate.canonicalId(),
                        candidate == null ? null : candidate.name(), status));
            } else if (candidate == null) {
                entries.add(new Entry(item.id(), item.name(), null, null, null, null,
                        Status.UNMATCHED));
            } else {
                Status status = namesDiffer(item.name(), candidate.name())
                        ? Status.CANDIDATE_NAME_CONFLICT : Status.UNCONFIRMED_CANDIDATE;
                entries.add(new Entry(item.id(), item.name(), null, null,
                        candidate.canonicalId(), candidate.name(), status));
            }
        }
        return new Resolution(entries);
    }

    private Map<String, CatalogLookup.Item> lookup(String provider, Set<String> ids) {
        List<String> all = List.copyOf(ids);
        Map<String, CatalogLookup.Item> result = new LinkedHashMap<>();
        for (int start = 0; start < all.size(); start += LOOKUP_BATCH_SIZE) {
            int end = Math.min(start + LOOKUP_BATCH_SIZE, all.size());
            result.putAll(catalog.findByProviderItemIds(
                    provider, Set.copyOf(all.subList(start, end))));
        }
        return result;
    }

    private static boolean namesDiffer(String source, String catalogName) {
        return source != null && !source.isBlank()
                && !source.strip().equalsIgnoreCase(catalogName.strip());
    }

    public record ProviderItem(long id, String name) {}

    public enum Status {
        CONFIRMED,
        CONFIRMED_NAME_CONFLICT,
        UNCONFIRMED_CANDIDATE,
        CANDIDATE_NAME_CONFLICT,
        UNMATCHED,
        CONFIRMED_PROVIDER_DIFFERENCE,
        DUPLICATE_CANONICAL_IDENTITY
    }

    public record Entry(
            long providerItemId,
            String providerName,
            Long canonicalItemId,
            String catalogName,
            Long candidateCanonicalItemId,
            String candidateName,
            Status status) {
        public boolean resolved() {
            return status == Status.CONFIRMED || status == Status.CONFIRMED_NAME_CONFLICT
                    || status == Status.CONFIRMED_PROVIDER_DIFFERENCE;
        }
    }

    public record Resolution(List<Entry> entries) {
        public Resolution {
            entries = List.copyOf(entries);
        }

        public boolean complete() {
            return entries.stream().allMatch(Entry::resolved);
        }
    }
}
