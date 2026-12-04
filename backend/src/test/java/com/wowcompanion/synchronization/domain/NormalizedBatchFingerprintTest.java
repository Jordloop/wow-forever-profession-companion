package com.wowcompanion.synchronization.domain;

import java.time.Instant;
import java.util.List;

import com.wowcompanion.catalog.application.CatalogPublication;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NormalizedBatchFingerprintTest {
    @Test
    void fingerprintsContentIndependentOfRecordOrderAndRetrievalTime() {
        Instant observedAt = Instant.parse("2026-01-01T10:00:00Z");
        NormalizedBatch.CatalogBatch first = new NormalizedBatch.CatalogBatch(
                "provider", "source", observedAt, observedAt.plusSeconds(5),
                true, false, List.of(item(1, "A"), item(2, "B")));
        NormalizedBatch.CatalogBatch repeated = new NormalizedBatch.CatalogBatch(
                "provider", "source", observedAt.plusSeconds(10), observedAt.plusSeconds(15),
                true, true, List.of(item(2, "B"), item(1, "A")));

        assertEquals(
                NormalizedBatchFingerprint.of(first),
                NormalizedBatchFingerprint.of(repeated));
        assertNotEquals(
                NormalizedBatchFingerprint.of(first),
                NormalizedBatchFingerprint.of(new NormalizedBatch.CatalogBatch(
                        "provider", "source", observedAt, observedAt.plusSeconds(5),
                        true, false, List.of(item(1, "Changed")))));
    }

    @Test
    void fingerprintsAnonymousMarketListingsIndependentOfEveryListingFieldOrder() {
        Instant observedAt = Instant.parse("2026-01-01T10:00:00Z");
        NormalizedBatch.MarketListing known = new NormalizedBatch.MarketListing(
                2770, null, 100, 4L, "SHORT", "source-a");
        NormalizedBatch.MarketListing unknown = new NormalizedBatch.MarketListing(
                2770, null, 100, null, "LONG", "source-b");
        NormalizedBatch.CurrentMarketBatch first = marketBatch(
                observedAt, List.of(known, unknown));
        NormalizedBatch.CurrentMarketBatch reordered = marketBatch(
                observedAt.plusSeconds(30), List.of(unknown, known));
        NormalizedBatch.CurrentMarketBatch changed = marketBatch(
                observedAt,
                List.of(known, new NormalizedBatch.MarketListing(
                        2770, null, 100, null, "LONG", "changed-source")));

        assertEquals(
                NormalizedBatchFingerprint.of(first),
                NormalizedBatchFingerprint.of(reordered));
        assertNotEquals(
                NormalizedBatchFingerprint.of(first),
                NormalizedBatchFingerprint.of(changed));
    }

    private static NormalizedBatch.CurrentMarketBatch marketBatch(
            Instant observedAt, List<NormalizedBatch.MarketListing> listings) {
        return new NormalizedBatch.CurrentMarketBatch(
                "provider",
                "source",
                observedAt,
                observedAt.plusSeconds(5),
                true,
                false,
                new MarketIdentity("US", "Normal", "Alliance"),
                true,
                false,
                listings,
                List.of());
    }

    private static CatalogPublication.Item item(long id, String name) {
        return new CatalogPublication.Item(
                id, Long.toString(id), name, null, "VERIFIED", "source");
    }
}
