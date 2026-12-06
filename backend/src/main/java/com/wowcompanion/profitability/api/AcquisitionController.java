package com.wowcompanion.profitability.api;

import java.util.UUID;

import com.wowcompanion.profitability.application.AcquisitionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/profitability")
public class AcquisitionController {
    private final AcquisitionService service;

    public AcquisitionController(AcquisitionService service) {
        this.service = service;
    }

    @GetMapping("/recipes/{recipeId}/acquisition")
    public AcquisitionService.Response calculate(
            @PathVariable String recipeId,
            @RequestParam(defaultValue = "1") long batches,
            @RequestParam(defaultValue = "LOWEST_ASK") String scenario,
            @RequestParam(required = false) UUID characterId,
            @RequestParam(defaultValue = "7") String inventoryFreshnessInterval) {
        return service.calculate(recipeId, batches, scenario, characterId, inventoryFreshnessInterval);
    }
}
