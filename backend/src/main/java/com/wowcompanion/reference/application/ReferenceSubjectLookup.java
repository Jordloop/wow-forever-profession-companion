package com.wowcompanion.reference.application;

import java.util.Map;
import java.util.Set;

public interface ReferenceSubjectLookup {
    record ItemLabel(String name, String sourceProvider) {}

    boolean exists(ReferenceEffectiveRead.Identity identity);

    Map<Long, ItemLabel> itemLabels(Set<Long> canonicalIds);

    String professionForRecipe(String canonicalRecipeId);
}
