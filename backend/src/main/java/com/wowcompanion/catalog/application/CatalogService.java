package com.wowcompanion.catalog.application;

import java.util.List;
import java.util.Map;

import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.catalog.persistence.CatalogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogService implements CatalogPublication {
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

    @Override
    @Transactional
    public void publish(CatalogPublication.Batch batch) {
        if (batch.provider() == null || batch.provider().isBlank()
                || batch.sourceObservedAt() == null || batch.retrievedAt() == null
                || batch.items().isEmpty()) {
            throw new InvalidRequestException("CATALOG_BATCH_INVALID",
                    "The catalog batch is incomplete.");
        }
        for (CatalogPublication.Item item : batch.items()) {
            if (item.canonicalId() <= 0 || item.providerItemId() == null
                    || item.providerItemId().isBlank() || item.name() == null
                    || item.name().isBlank() || item.vendorSellCopper() != null
                    && item.vendorSellCopper() < 0) {
                throw new InvalidRequestException("CATALOG_ITEM_INVALID",
                        "A catalog item failed validation.");
            }
        }
        repository.publish(batch);
    }
}
