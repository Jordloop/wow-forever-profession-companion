package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;
import java.util.Map;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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
            new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog), false);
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
    void acceptanceSamplesContainOnlyMappedSourceStatistics() {
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of());
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(
                Map.of("10", new CatalogLookup.Item(1, 101, "One")));
        Logger logger = (Logger) LoggerFactory.getLogger(TkCurrentMarketNormalizer.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog), true)
                    .normalize(mapper.readTree(OVERVIEW), Instant.ofEpochMilli(2000));
            assertEquals(2, appender.list.size());
            assertEquals("TK source overview observedAt=1970-01-01T00:00:01Z items=2 listings=3 units=12",
                    appender.list.get(0).getFormattedMessage());
            assertEquals("TK source sample providerItemId=10 canonicalItemId=101 ask=10 median=30 listings=2 units=8",
                    appender.list.get(1).getFormattedMessage());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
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
