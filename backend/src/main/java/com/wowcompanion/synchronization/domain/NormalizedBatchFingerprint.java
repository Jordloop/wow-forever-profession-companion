package com.wowcompanion.synchronization.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Comparator;

public final class NormalizedBatchFingerprint {
    private NormalizedBatchFingerprint() {}

    public static String of(NormalizedBatch batch) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            write(digest, "header", batch.getClass().getSimpleName(), batch.provider(),
                    batch.provenance(), batch.complete());
            if (batch instanceof NormalizedBatch.CatalogBatch catalog) {
                catalog.items().stream()
                        .sorted(Comparator.comparingLong(NormalizedBatch.CatalogItem::canonicalId))
                        .forEach(item -> write(digest, "item", item.canonicalId(),
                                item.providerItemId(), item.name(), item.vendorSellCopper(),
                                item.verificationStatus(), item.provenance()));
            } else if (batch instanceof NormalizedBatch.ProfessionReferenceBatch reference) {
                reference.records().stream()
                        .sorted(Comparator.comparing(NormalizedBatch.ProfessionReference::profession)
                                .thenComparing(NormalizedBatch.ProfessionReference::subjectType)
                                .thenComparing(NormalizedBatch.ProfessionReference::subjectKey))
                        .forEach(item -> write(digest, "reference", item.profession(),
                                item.subjectType(), item.subjectKey(), item.displayName(),
                                item.minimumSkill(), item.rankCap(), item.verificationStatus(),
                                item.provenance()));
            } else if (batch instanceof NormalizedBatch.CurrentMarketBatch current) {
                write(digest, "market", current.market().region(), current.market().ruleset(),
                        current.market().faction(), current.listingRecordsSupported(),
                        current.maximumPriceVerified());
                current.listings().stream()
                        .sorted(Comparator.comparingLong(NormalizedBatch.MarketListing::canonicalItemId)
                                .thenComparing(NormalizedBatch.MarketListing::providerListingId,
                                        Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparingLong(NormalizedBatch.MarketListing::unitPriceCopper)
                                .thenComparing(NormalizedBatch.MarketListing::availableQuantity,
                                        Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(NormalizedBatch.MarketListing::timeLeft,
                                        Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(NormalizedBatch.MarketListing::provenance,
                                        Comparator.nullsFirst(Comparator.naturalOrder())))
                        .forEach(item -> write(digest, "listing", item.canonicalItemId(),
                                item.providerListingId(), item.unitPriceCopper(),
                                item.availableQuantity(), item.timeLeft(), item.provenance()));
                current.aggregates().stream()
                        .sorted(Comparator.comparingLong(NormalizedBatch.MarketAggregate::canonicalItemId))
                        .forEach(item -> write(digest, "aggregate", item.canonicalItemId(),
                                item.minimumUnitPriceCopper(), item.listingWeightedMedianCopper(),
                                item.quantityWeightedMedianCopper(),
                                item.verifiedMaximumUnitPriceCopper(), item.listingCount(),
                                item.totalSupply(), item.supplyComplete(),
                                item.itemCoverageComplete(), item.medianMethod(), item.provenance()));
            } else if (batch instanceof NormalizedBatch.HistoricalMarketBatch history) {
                write(digest, "market", history.market().region(), history.market().ruleset(),
                        history.market().faction());
                history.observations().stream()
                        .sorted(Comparator.comparingLong(NormalizedBatch.HistoricalObservation::canonicalItemId)
                                .thenComparing(NormalizedBatch.HistoricalObservation::observedAt))
                        .forEach(item -> write(digest, "observation", item.canonicalItemId(),
                                item.observedAt(), item.minimumUnitPriceCopper(),
                                item.listingWeightedMedianCopper(),
                                item.quantityWeightedMedianCopper(),
                                item.verifiedMaximumUnitPriceCopper(), item.listingCount(),
                                item.totalSupply(), item.supplyComplete(), item.medianMethod(),
                                item.provenance()));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to fingerprint normalized provider data.", exception);
        }
    }

    private static void write(MessageDigest digest, Object... values) {
        updateInt(digest, values.length);
        for (Object value : values) {
            if (value == null) {
                updateInt(digest, -1);
            } else {
                byte[] encoded = value.toString().getBytes(StandardCharsets.UTF_8);
                updateInt(digest, encoded.length);
                digest.update(encoded);
            }
        }
    }

    private static void updateInt(MessageDigest digest, int value) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value).array());
    }
}
