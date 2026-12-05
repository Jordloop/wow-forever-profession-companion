package com.wowcompanion.synchronization.provider.tk;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogLookup;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TkIdentityResolverTest {
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final TkIdentityResolver resolver = new TkIdentityResolver(catalog);

    @Test
    void automaticallyMapsMatchingCandidatesAndPreservesConflictsAndMissingItems() {
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of(
                "10", new CatalogLookup.Item(1, 101, "Known"),
                "11", new CatalogLookup.Item(2, 102, "Old Name")));
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of(
                "12", new CatalogLookup.Item(3, 103, "Same"),
                "13", new CatalogLookup.Item(4, 104, "Different")));

        var result = resolver.resolve(List.of(
                new TkIdentityResolver.ProviderItem(10, "known"),
                new TkIdentityResolver.ProviderItem(11, "New Name"),
                new TkIdentityResolver.ProviderItem(12, "Same"),
                new TkIdentityResolver.ProviderItem(13, "Other"),
                new TkIdentityResolver.ProviderItem(14, null)));

        assertEquals(List.of(
                TkIdentityResolver.Status.CONFIRMED,
                TkIdentityResolver.Status.CONFIRMED_NAME_CONFLICT,
                TkIdentityResolver.Status.AUTO_MATCH,
                TkIdentityResolver.Status.CANDIDATE_NAME_CONFLICT,
                TkIdentityResolver.Status.UNMATCHED),
                result.entries().stream().map(TkIdentityResolver.Entry::status).toList());
        assertTrue(result.entries().get(0).resolved());
        assertFalse(result.entries().get(1).resolved());
        assertTrue(result.entries().get(2).resolved());
        assertEquals(103L, result.entries().get(2).candidateCanonicalItemId());
        assertEquals(103L, result.entries().get(2).canonicalItemId());
        assertFalse(result.complete());
    }

    @Test
    void reportsConflictingExistingProviderMappings() {
        when(catalog.findByProviderItemIds(eq("TK"), anySet()))
                .thenReturn(Map.of("10", new CatalogLookup.Item(1, 101, "A")));
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of("10", new CatalogLookup.Item(2, 102, "A")));
        var result = resolver.resolve(List.of(new TkIdentityResolver.ProviderItem(10, "A")));
        assertEquals(TkIdentityResolver.Status.CONFIRMED_PROVIDER_DIFFERENCE,
                result.entries().getFirst().status());
        assertEquals(102L, result.entries().getFirst().candidateCanonicalItemId());
        assertFalse(result.complete());
    }

    @Test
    void refusesDuplicateProviderIdsAndMultipleTkIdsMappedToOneCanonicalItem() {
        var duplicate = List.of(
                new TkIdentityResolver.ProviderItem(10, "A"),
                new TkIdentityResolver.ProviderItem(10, "B"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolve(duplicate));

        var item = new CatalogLookup.Item(1, 101, "A");
        when(catalog.findByProviderItemIds(eq("TK"), anySet()))
                .thenReturn(Map.of("10", item, "11", item));
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of());
        var result = resolver.resolve(List.of(
                new TkIdentityResolver.ProviderItem(10, "A"),
                new TkIdentityResolver.ProviderItem(11, "A")));
        assertEquals(Set.of(TkIdentityResolver.Status.DUPLICATE_CANONICAL_IDENTITY),
                Set.copyOf(result.entries().stream().map(TkIdentityResolver.Entry::status).toList()));
        assertFalse(result.complete());
    }

    @Test
    void rejectsPlaceholderNamesAndReverseMappingConflictsOutsideSnapshot() {
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of(
                "10", new CatalogLookup.Item(1, 101, "Item 10"),
                "11", new CatalogLookup.Item(2, 102, "Eleven"),
                "12", new CatalogLookup.Item(3, 103, "Twelve")));
        when(catalog.findProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of(
                102L, Set.of("99"), 103L, Set.of("12", "98")));
        var result = resolver.resolve(List.of(
                new TkIdentityResolver.ProviderItem(10, "Item 10"),
                new TkIdentityResolver.ProviderItem(11, "Eleven"),
                new TkIdentityResolver.ProviderItem(12, "Twelve")));
        assertEquals(List.of(TkIdentityResolver.Status.CANDIDATE_NAME_CONFLICT,
                TkIdentityResolver.Status.DUPLICATE_CANONICAL_IDENTITY,
                TkIdentityResolver.Status.DUPLICATE_CANONICAL_IDENTITY),
                result.entries().stream().map(TkIdentityResolver.Entry::status).toList());
        assertFalse(result.complete());
    }
}
