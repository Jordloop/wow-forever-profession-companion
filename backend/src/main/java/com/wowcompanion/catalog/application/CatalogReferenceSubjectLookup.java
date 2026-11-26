package com.wowcompanion.catalog.application;

import java.util.Map;
import java.util.Set;

import com.wowcompanion.reference.application.CanonicalReferenceIdentity;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.reference.application.ReferenceSubjectLookup;
import org.springframework.stereotype.Component;

@Component
public class CatalogReferenceSubjectLookup implements ReferenceSubjectLookup {
    private final CatalogLookup catalog;

    public CatalogReferenceSubjectLookup(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    @Override
    public boolean exists(ReferenceEffectiveRead.Identity identity) {
        return switch (identity.subjectType()) {
            case "gathering" -> canonicalItemExists(identity.subjectKey());
            case "recipe" -> catalog.recipeExists(
                    identity.profession(), identity.subjectKey());
            case "recipe_material" -> catalog.recipeMaterialExists(
                    identity.profession(),
                    CanonicalReferenceIdentity.recipeIdFromMaterialContext(identity.contextKey()),
                    canonicalItemId(identity.subjectKey()));
            default -> false;
        };
    }

    @Override
    public Map<Long, ItemLabel> itemLabels(Set<Long> canonicalIds) {
        return catalog.findByCanonicalIds(canonicalIds).entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> new ItemLabel(
                                entry.getValue().name(), entry.getValue().sourceProvider())));
    }

    public String professionForRecipe(String canonicalRecipeId) {
        return catalog.professionForRecipe(canonicalRecipeId);
    }

    private boolean canonicalItemExists(String subjectKey) {
        try {
            long canonicalId = Long.parseLong(subjectKey);
            return canonicalId > 0 && catalog.findByCanonicalId(canonicalId).isPresent();
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static long canonicalItemId(String subjectKey) {
        try {
            long canonicalId = Long.parseLong(subjectKey);
            if (canonicalId > 0) {
                return canonicalId;
            }
        } catch (NumberFormatException ignored) {
            // The public validation layer reports one stable identity error.
        }
        throw new com.wowcompanion.shared.application.InvalidRequestException(
                "REFERENCE_IDENTITY_INVALID", "The reference subject identity is invalid.");
    }
}
