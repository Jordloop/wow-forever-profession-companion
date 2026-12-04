package com.wowcompanion.catalog.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.wowcompanion.shared.domain.ProviderSource;
import com.wowcompanion.shared.domain.SyncCoverage;

public interface CatalogPublication {
    record Item(
            Long canonicalId,
            String providerItemId,
            String name,
            Long vendorSellCopper,
            String verificationStatus,
            String provenance,
            boolean vendorSellPricePresent,
            List<ProviderSource> sources) {
        public Item(
                long canonicalId,
                String providerItemId,
                String name,
                Long vendorSellCopper,
                String verificationStatus,
                String provenance) {
            this(Long.valueOf(canonicalId), providerItemId, name, vendorSellCopper,
                    verificationStatus, provenance, true, List.of());
        }

        public Item {
            sources = List.copyOf(sources);
        }
    }

    record Batch(
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Item> items,
            SyncCoverage coverage) {
        public Batch(
                String provider,
                Instant sourceObservedAt,
                Instant retrievedAt,
                List<Item> items) {
            this(provider, sourceObservedAt, retrievedAt, items,
                    SyncCoverage.unspecified(items.size()));
        }

        public Batch {
            items = List.copyOf(items);
        }
    }

    record RecipeMaterial(String providerItemId, int quantity) {}

    record Recipe(
            String providerRecipeId,
            String profession,
            String name,
            String category,
            String categoryParent,
            Integer learnedSkill,
            Integer skillOrange,
            Integer skillYellow,
            Integer skillGreen,
            Integer skillGrey,
            String outputProviderItemId,
            Integer outputQuantityMin,
            Integer outputQuantityMax,
            List<String> trainingRequirements,
            String sourceClassification,
            String verificationStatus,
            String provenance,
            List<ProviderSource> sources,
            List<RecipeMaterial> materials) {
        public Recipe {
            trainingRequirements = List.copyOf(trainingRequirements);
            sources = List.copyOf(sources);
            materials = List.copyOf(materials);
        }
    }

    void publish(Batch batch);

    int publishRecipes(
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Recipe> recipes,
            Set<String> completedScopes);
}
