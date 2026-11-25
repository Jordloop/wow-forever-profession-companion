package com.wowcompanion.catalog.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.catalog.application.CatalogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CatalogController {
    private final CatalogService service;

    public CatalogController(CatalogService service) {
        this.service = service;
    }

    @GetMapping("/catalog/items")
    public List<Map<String, Object>> items(@RequestParam(defaultValue = "") String q) {
        return service.items(q);
    }

    @GetMapping("/catalog/recipes")
    public List<Map<String, Object>> recipes(@RequestParam(defaultValue = "") String profession) {
        return service.recipes(profession);
    }

    @GetMapping("/catalog/recipes/{recipeId}/materials")
    public List<Map<String, Object>> recipeMaterials(@PathVariable String recipeId) {
        return service.recipeMaterials(recipeId);
    }
}
