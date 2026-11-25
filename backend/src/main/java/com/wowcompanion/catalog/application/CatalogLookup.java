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
            Instant retrievedAt) {
        public Item(long internalId, long canonicalId, String name) {
            this(internalId, canonicalId, name, null, null, null);
        }
    }

    Optional<Item> findByCanonicalId(long canonicalId);

    Optional<Long> findInternalId(long canonicalId);

    Map<Long, Item> findByCanonicalIds(Set<Long> canonicalIds);

    Map<Long, Item> findByInternalIds(Set<Long> internalIds);

    boolean recipeExists(String profession, String canonicalRecipeId);

    boolean recipeMaterialExists(
            String profession, String canonicalRecipeId, long canonicalItemId);

    String professionForRecipe(String canonicalRecipeId);
}
