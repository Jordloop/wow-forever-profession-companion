package com.wowcompanion.catalog.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.catalog.application.CatalogService;
import jakarta.servlet.http.HttpServletResponse;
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
    public List<Map<String, Object>> items(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) Integer limit,
            @RequestParam(defaultValue = "0") int offset,
            HttpServletResponse response) {
        if (limit == null && offset == 0) {
            return service.items(q);
        }
        List<Map<String, Object>> items = service.items(q, limit == null ? 100 : limit, offset);
        response.setHeader("X-Catalog-Paginated", "true");
        return items;
    }

    @GetMapping("/catalog/items/{itemId}")
    public Map<String, Object> item(@PathVariable long itemId) {
        return service.item(itemId);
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
