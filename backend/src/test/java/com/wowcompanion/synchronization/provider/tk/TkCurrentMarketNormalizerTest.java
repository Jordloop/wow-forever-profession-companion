package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;
import java.util.Map;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TkCurrentMarketNormalizerTest {
    private static final String OVERVIEW = """
            {"house":{"key":"us-2-111","region":"us","faction":"alliance",
              "ruleset":2,"grp":2,"house":111,"snapshot":1000,
              "items":2,"units":12,"listings":3},"t":1000,
              "f":["listed","extra","median","ask","listings"],
              "items":[{"id":10,"name":"One","o":[8,null,30,10,2]},
                       {"id":11,"name":"Two","o":[4,0,null,null,1]}]}
            """;
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final TkCurrentMarketNormalizer normalizer =
            new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog));
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void decodesNamedFieldsPreservesUnknownsAndReconcilesCoverage() {
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of(
                "10", new CatalogLookup.Item(1, 101, "One"),
                "11", new CatalogLookup.Item(2, 102, "Two")));
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of());
        var result = normalize(OVERVIEW);
        var batch = result.batch();
        assertEquals(2, batch.aggregates().size());
        var first = batch.aggregates().get(0);
        assertEquals(101, first.canonicalItemId());
        assertEquals(10L, first.minimumUnitPriceCopper());
        assertEquals(30L, first.quantityWeightedMedianCopper());
        assertEquals(8L, first.totalSupply());
        assertNull(first.listingWeightedMedianCopper());
        assertNull(first.verifiedMaximumUnitPriceCopper());
        assertNull(batch.aggregates().get(1).minimumUnitPriceCopper());
        assertNull(batch.aggregates().get(1).quantityWeightedMedianCopper());
        assertFalse(batch.listingRecordsSupported());
        assertEquals(Instant.ofEpochMilli(1000), batch.sourceObservedAt());
    }

    @Test
    void publishesMappedSubsetAndAccountsForUnmatchedIdentities() {
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of());
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of(
                "10", new CatalogLookup.Item(1, 101, "One")));
        var result = normalize(OVERVIEW);
        assertEquals(1, result.batch().aggregates().size());
        assertEquals(2, result.batch().mappingCoverage().totalItems());
        assertEquals(1, result.batch().mappingCoverage().mappedItems());
        assertEquals(2, result.identities().entries().size());
        assertEquals(TkIdentityResolver.Status.AUTO_MATCH,
                result.identities().entries().get(0).status());
        assertEquals(TkIdentityResolver.Status.UNMATCHED,
                result.identities().entries().get(1).status());
    }

    @Test
    void rejectsIncompleteOrInconsistentProviderResponses() {
        assertThrows(SyncProviderException.class,
                () -> normalize(OVERVIEW.replace("\"units\":12", "\"units\":13")));
        assertThrows(SyncProviderException.class,
                () -> normalize(OVERVIEW.replace("\"snapshot\":1000", "\"snapshot\":999")));
        assertThrows(SyncProviderException.class,
                () -> normalize(OVERVIEW.replace("\"extra\"", "\"ask\"")));
        assertThrows(SyncProviderException.class,
                () -> normalize(OVERVIEW.replace("[4,0,null,null,1]", "[4,0,null,null]")));
    }

    @Test
    void sourceFingerprintDoesNotDependOnMappingButDetectsChangesToUnresolvedRecords() {
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(
                Map.of("10", new CatalogLookup.Item(1, 101, "One")));
        var partial = normalize(OVERVIEW).batch().mappingCoverage().sourceFingerprint();
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of(
                "10", new CatalogLookup.Item(1, 101, "One"),
                "11", new CatalogLookup.Item(2, 102, "Two")));
        var mapped = normalize(OVERVIEW).batch().mappingCoverage().sourceFingerprint();
        assertEquals(partial, mapped);
        var changed = normalize(OVERVIEW.replace("[4,0,null,null,1]", "[4,0,9,null,1]"))
                .batch().mappingCoverage().sourceFingerprint();
        assertNotEquals(partial, changed);
    }

    private TkCurrentMarketNormalizer.Result normalize(String json) {
        return normalizer.normalize(mapper.readTree(json), Instant.ofEpochMilli(2000));
    }
}
