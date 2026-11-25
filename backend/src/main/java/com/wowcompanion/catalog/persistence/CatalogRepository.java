package com.wowcompanion.catalog.persistence;

import java.util.List;
import java.util.Map;

import com.wowcompanion.catalog.application.CatalogPublication;

public interface CatalogRepository {
    List<Map<String, Object>> searchItems(String query);

    List<Map<String, Object>> searchRecipes(String profession);

    List<Map<String, Object>> recipeMaterials(String recipeId);

    void publish(CatalogPublication.Batch batch);
}
