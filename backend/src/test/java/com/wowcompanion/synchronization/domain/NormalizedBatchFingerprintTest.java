package com.wowcompanion.synchronization.domain;

import java.time.Instant;
import java.util.List;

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

    private static NormalizedBatch.CatalogItem item(long id, String name) {
        return new NormalizedBatch.CatalogItem(
                id, Long.toString(id), name, null, "VERIFIED", "source");
    }
}
