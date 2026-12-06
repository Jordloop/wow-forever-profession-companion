package com.wowcompanion.profitability.api;

import java.util.UUID;

import com.wowcompanion.profitability.application.OpportunityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/opportunities")
public class OpportunityController {
    private final OpportunityService service;

    public OpportunityController(OpportunityService service) {
        this.service = service;
    }

    @GetMapping
    public OpportunityService.Response discover(
            @RequestParam(required = false) String profession,
            @RequestParam(required = false) UUID characterId,
            @RequestParam(defaultValue = "LOWEST_ASK") String scenario,
            @RequestParam(defaultValue = "7") String inventoryFreshnessInterval,
            @RequestParam(defaultValue = "false") boolean ownedMaterialsOnly,
            @RequestParam(defaultValue = "AVAILABLE") String eligibility,
            @RequestParam(defaultValue = "50") int limit) {
        return service.discover(profession, characterId, scenario, inventoryFreshnessInterval,
                ownedMaterialsOnly, OpportunityService.EligibilityFilter.fromRequest(eligibility), limit);
    }

    @GetMapping("/recipes/{recipeId}/sell-versus-process")
    public OpportunityService.SellVersusProcessResponse compareSellVersusProcess(
            @PathVariable String recipeId,
            @RequestParam(defaultValue = "1") long batches,
            @RequestParam(defaultValue = "LOWEST_ASK") String scenario,
            @RequestParam(required = false) UUID characterId,
            @RequestParam(defaultValue = "7") String inventoryFreshnessInterval) {
        return service.compareSellVersusProcess(
                recipeId, batches, scenario, characterId, inventoryFreshnessInterval);
    }
}
