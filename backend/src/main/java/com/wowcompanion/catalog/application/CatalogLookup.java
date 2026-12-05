package com.wowcompanion.catalog.application;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface CatalogLookup {
    record Item(
            long internalId,
            long canonicalId,
            String name,
            String sourceProvider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Long vendorSellCopper,
            String vendorSellSourceProvider,
            Instant vendorSellRetrievedAt) {
        public Item(long internalId, long canonicalId, String name) {
            this(internalId, canonicalId, name, null, null, null, null, null, null);
        }

        public Item(
                long internalId,
                long canonicalId,
                String name,
                String sourceProvider,
                Instant sourceObservedAt,
                Instant retrievedAt) {
            this(internalId, canonicalId, name, sourceProvider, sourceObservedAt,
                    retrievedAt, null, null, null);
        }

        public Item(
                long internalId,
                long canonicalId,
                String name,
                String sourceProvider,
                Instant sourceObservedAt,
                Instant retrievedAt,
                Long vendorSellCopper) {
            this(internalId, canonicalId, name, sourceProvider, sourceObservedAt,
                    retrievedAt, vendorSellCopper, null, null);
        }
    }

    Optional<Item> findByCanonicalId(long canonicalId);

    Optional<Long> findInternalId(long canonicalId);

    Map<Long, Item> findByCanonicalIds(Set<Long> canonicalIds);

    Map<Long, Item> findByInternalIds(Set<Long> internalIds);

    Map<String, Item> findByProviderItemIds(String provider, Set<String> providerItemIds);

    Optional<String> findProviderItemId(String provider, long canonicalItemId);

    Map<Long, Set<String>> findProviderItemIds(String provider, Set<Long> canonicalItemIds);

    boolean recipeExists(String profession, String canonicalRecipeId);

    boolean recipeMaterialExists(
            String profession, String canonicalRecipeId, long canonicalItemId);

    String professionForRecipe(String canonicalRecipeId);
}
