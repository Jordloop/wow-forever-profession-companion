package com.wowcompanion.catalog.application;

import java.time.Instant;
import java.util.List;

public interface CatalogPublication {
    record Item(
            long canonicalId,
            String providerItemId,
            String name,
            Long vendorSellCopper,
            String verificationStatus,
            String provenance) {}

    record Batch(
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Item> items) {
        public Batch {
            items = List.copyOf(items);
        }
    }

    void publish(Batch batch);
}
