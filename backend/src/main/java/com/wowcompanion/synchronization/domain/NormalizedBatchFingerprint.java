package com.wowcompanion.synchronization.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Comparator;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.reference.application.ProfessionReferencePublication;

public final class NormalizedBatchFingerprint {
    private NormalizedBatchFingerprint() {}

    public static String of(NormalizedBatch batch) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            write(digest, "header", batch.getClass().getSimpleName(), batch.provider(),
                    batch.provenance(), batch.complete());
            if (batch instanceof NormalizedBatch.CatalogBatch catalog) {
                catalog.items().stream()
                        .sorted(Comparator.comparing(CatalogPublication.Item::providerItemId))
                        .forEach(item -> write(digest, "item", item.canonicalId(),
                                item.providerItemId(), item.name(), item.vendorSellCopper(),
                                item.verificationStatus(), item.provenance(),
                                item.vendorSellPricePresent(), item.sources()));
                write(digest, "coverage", catalog.coverage());
            } else if (batch instanceof NormalizedBatch.ProfessionReferenceBatch reference) {
                reference.records().stream()
                        .sorted(Comparator.comparing(ProfessionReferencePublication.Entry::profession)
                                .thenComparing(ProfessionReferencePublication.Entry::subjectType)
                                .thenComparing(ProfessionReferencePublication.Entry::subjectKey))
                        .forEach(item -> write(digest, "reference", item.profession(),
                                item.subjectType(), item.subjectKey(), item.displayName(),
                                item.minimumSkill(), item.rankCap(), item.verificationStatus(),
                                item.provenance(), item.sources()));
                write(digest, "coverage", reference.coverage());
                reference.completedScopes().stream().sorted()
                        .forEach(scope -> write(digest, "completed-scope", scope));
                reference.incompleteScopes().entrySet().stream()
                        .sorted(java.util.Map.Entry.comparingByKey())
                        .forEach(scope -> write(digest, "incomplete-scope",
                                scope.getKey(), scope.getValue()));
                reference.recipes().stream()
                        .sorted(Comparator.comparing(CatalogPublication.Recipe::providerRecipeId))
                        .forEach(recipe -> {
                            write(digest, "recipe", recipe.providerRecipeId(),
                                    recipe.profession(), recipe.name(), recipe.category(),
                                    recipe.categoryParent(), recipe.learnedSkill(),
                                    recipe.skillOrange(), recipe.skillYellow(), recipe.skillGreen(),
                                    recipe.skillGrey(), recipe.outputProviderItemId(),
                                    recipe.outputQuantityMin(), recipe.outputQuantityMax(),
                                    recipe.trainingRequirements(), recipe.sourceClassification(),
                                    recipe.verificationStatus(), recipe.provenance(), recipe.sources());
                            recipe.materials().stream()
                                    .sorted(Comparator.comparing(
                                            CatalogPublication.RecipeMaterial::providerItemId))
                                    .forEach(material -> write(digest, "material",
                                            recipe.providerRecipeId(), material.providerItemId(),
                                            material.quantity()));
                        });
                reference.relatedCatalogItems().stream()
                        .sorted(Comparator.comparing(CatalogPublication.Item::providerItemId))
                        .forEach(item -> write(digest, "related-item", item.providerItemId(),
                                item.name(), item.vendorSellCopper(),
                                item.vendorSellPricePresent(), item.sources()));
            } else if (batch instanceof NormalizedBatch.CurrentMarketBatch current) {
                write(digest, "market", current.market().region(), current.market().ruleset(),
                        current.market().faction(), current.listingRecordsSupported(),
                        current.maximumPriceVerified());
                if (current.mappingCoverage() != null) {
                    write(digest, "mapping-coverage", current.mappingCoverage().totalItems(),
                            current.mappingCoverage().mappedItems(),
                            current.mappingCoverage().sourceFingerprint());
                }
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
