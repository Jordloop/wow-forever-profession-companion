package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;

import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TkHistoryNormalizerTest {
    private static final String HISTORY = """
            {"house":{"key":"us-2-111","region":"us","faction":"alliance",
              "ruleset":2,"grp":2,"house":111},"item":{"id":10},
              "f":["median","ask","listed","listings","hi"],
              "series":{"t":[1000,3601000],"ask":[10,null],"median":[20,null],
                "listed":[5,null],"listings":[2,null],"hi":[999,999]}}
            """;
    private final TkHistoryNormalizer normalizer = new TkHistoryNormalizer(false);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void preservesGapsUnknownValuesAndIgnoresTradeHighs() {
        var points = normalize(HISTORY);
        assertEquals(2, points.size());
        assertEquals(10L, points.get(0).minimumUnitPriceCopper());
        assertEquals(20L, points.get(0).quantityWeightedMedianCopper());
        assertNull(points.get(0).verifiedMaximumUnitPriceCopper());
        assertNull(points.get(1).minimumUnitPriceCopper());
        assertNull(points.get(1).totalSupply());
        assertFalse(points.get(1).supplyComplete());
        assertEquals(101, points.get(1).canonicalItemId());
    }

    @Test
    void permitsEmptyHistoryAndRejectsBadAlignmentOrIdentity() {
        var empty = HISTORY.replace("[1000,3601000]", "[]")
                .replace("[10,null]", "[]").replace("[20,null]", "[]")
                .replace("[5,null]", "[]").replace("[2,null]", "[]")
                .replace("[999,999]", "[]");
        assertTrue(normalize(empty).isEmpty());
        assertThrows(SyncProviderException.class,
                () -> normalize(HISTORY.replace("[20,null]", "[20]")));
        assertThrows(SyncProviderException.class,
                () -> normalize(HISTORY.replace("\"id\":10", "\"id\":11")));
        assertThrows(SyncProviderException.class,
                () -> normalize(HISTORY.replace("[1000,3601000]", "[3601000,1000]")));
    }

    @Test
    void retainsOnlyTheRollingThirtyDayWindow() {
        var points = normalizer.normalize(mapper.readTree(HISTORY), 10, 101,
                Instant.ofEpochMilli(1000).plusSeconds(30 * 24 * 60 * 60));
        assertEquals(2, points.size());
        var later = normalizer.normalize(mapper.readTree(HISTORY), 10, 101,
                Instant.ofEpochMilli(1001).plusSeconds(30 * 24 * 60 * 60));
        assertEquals(1, later.size());
        assertEquals(3_601_000L, later.get(0).observedAt().toEpochMilli());
    }

    private java.util.List<com.wowcompanion.synchronization.domain.NormalizedBatch.HistoricalObservation>
            normalize(String json) {
        return normalizer.normalize(mapper.readTree(json), 10, 101,
                Instant.ofEpochMilli(3602000));
    }
}
