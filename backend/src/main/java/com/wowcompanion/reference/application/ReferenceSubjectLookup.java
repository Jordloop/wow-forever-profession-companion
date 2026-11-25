package com.wowcompanion.reference.application;

import java.util.Map;
import java.util.Set;

public interface ReferenceSubjectLookup {
    boolean exists(ReferenceEffectiveRead.Identity identity);

    Map<Long, String> itemNames(Set<Long> canonicalIds);

    String professionForRecipe(String canonicalRecipeId);
}
