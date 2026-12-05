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
        Set<Long> candidateIds = new HashSet<>();
        candidates.values().forEach(item -> candidateIds.add(item.canonicalId()));
        confirmed.values().forEach(item -> candidateIds.add(item.canonicalId()));
        Map<Long, Set<String>> reverse = reverseLookup(candidateIds);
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
                        || reverse.getOrDefault(mapped.canonicalId(), Set.of()).size() > 1
                        ? Status.DUPLICATE_CANONICAL_IDENTITY
                        : candidate != null && candidate.canonicalId() != mapped.canonicalId()
                                ? Status.CONFIRMED_PROVIDER_DIFFERENCE
                        : !namesMatch(item.name(), mapped.name(), item.id())
                                ? Status.CONFIRMED_NAME_CONFLICT : Status.CONFIRMED;
                entries.add(new Entry(item.id(), item.name(), mapped.canonicalId(),
                        mapped.name(), candidate == null ? null : candidate.canonicalId(),
                        candidate == null ? null : candidate.name(), status));
            } else if (candidate == null) {
                entries.add(new Entry(item.id(), item.name(), null, null, null, null,
                        Status.UNMATCHED));
            } else {
                Set<String> existing = reverse.getOrDefault(candidate.canonicalId(), Set.of());
                Status status = !existing.isEmpty() && !existing.equals(Set.of(id))
                        ? Status.DUPLICATE_CANONICAL_IDENTITY
                        : namesMatch(item.name(), candidate.name(), item.id())
                                ? Status.AUTO_MATCH : Status.CANDIDATE_NAME_CONFLICT;
                entries.add(new Entry(item.id(), item.name(),
                        status == Status.AUTO_MATCH ? candidate.canonicalId() : null,
                        status == Status.AUTO_MATCH ? candidate.name() : null,
                        candidate.canonicalId(), candidate.name(), status));
            }
        }
        Map<Long, Long> counts = entries.stream().filter(Entry::resolved)
                .collect(java.util.stream.Collectors.groupingBy(
                        Entry::canonicalItemId, java.util.stream.Collectors.counting()));
        entries.replaceAll(entry -> entry.resolved() && counts.get(entry.canonicalItemId()) > 1
                ? new Entry(entry.providerItemId(), entry.providerName(), entry.canonicalItemId(),
                        entry.catalogName(), entry.candidateCanonicalItemId(), entry.candidateName(),
                        Status.DUPLICATE_CANONICAL_IDENTITY)
                : entry);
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

    private Map<Long, Set<String>> reverseLookup(Set<Long> ids) {
        List<Long> all = List.copyOf(ids);
        Map<Long, Set<String>> result = new HashMap<>();
        for (int start = 0; start < all.size(); start += LOOKUP_BATCH_SIZE) {
            int end = Math.min(start + LOOKUP_BATCH_SIZE, all.size());
            result.putAll(catalog.findProviderItemIds("TK", Set.copyOf(all.subList(start, end))));
        }
        return result;
    }

    private static boolean namesMatch(String source, String catalogName, long id) {
        return source != null && !source.isBlank() && catalogName != null
                && !catalogName.isBlank()
                && !source.strip().equalsIgnoreCase("Item " + id)
                && source.strip().equalsIgnoreCase(catalogName.strip());
    }

    public record ProviderItem(long id, String name) {}

    public enum Status {
        CONFIRMED,
        AUTO_MATCH,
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
            return status == Status.CONFIRMED || status == Status.AUTO_MATCH;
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
