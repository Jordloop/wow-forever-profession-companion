package com.wowcompanion.catalog.application;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface EffectiveRecipeRead {
    record Recipe(Map<String, Object> fields, List<Map<String, Object>> materials) {}

    Optional<Recipe> effectiveRecipe(String recipeId);
}
