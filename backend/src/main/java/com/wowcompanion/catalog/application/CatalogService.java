package com.wowcompanion.catalog.application;

import java.util.List;
import java.util.Map;

import com.wowcompanion.catalog.persistence.CatalogRepository;
import org.springframework.stereotype.Service;

@Service
public class CatalogService {
    private final CatalogRepository repository;

    public CatalogService(CatalogRepository repository) {
        this.repository = repository;
    }

    public List<Map<String, Object>> items(String query) {
        return repository.searchItems(query);
    }

    public List<Map<String, Object>> recipes(String profession) {
        return repository.searchRecipes(profession);
    }

    public List<Map<String, Object>> recipeMaterials(String recipeId) {
        return repository.recipeMaterials(recipeId);
    }
}
