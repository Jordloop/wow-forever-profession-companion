package com.wowcompanion.profitability.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.profitability.application.OpportunityService;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class OpportunityControllerTest {
    @Test
    void forwardsDynamicFiltersAndReturnsSeparateRankings() throws Exception {
        OpportunityService service = mock(OpportunityService.class);
        UUID characterId = UUID.randomUUID();
        when(service.discover("Tailoring", characterId, "QUANTITY_WEIGHTED_MEDIAN",
                "14", true, OpportunityService.EligibilityFilter.POTENTIAL, 10))
                .thenReturn(new OpportunityService.Response(
                        Instant.parse("2026-12-05T12:00:00Z"),
                        characterId,
                        EconomicPolicy.PricingScenario.QUANTITY_WEIGHTED_MEDIAN,
                        OpportunityService.EligibilityFilter.POTENTIAL,
                        new MarketScope("US", "Normal", "Alliance"),
                        Map.of("mappingComplete", false),
                        List.of("Tailoring"),
                        false,
                        true,
                        true,
                        false,
                        true,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of()));
        MockMvc mockMvc = standaloneSetup(new OpportunityController(service)).build();

        mockMvc.perform(get("/api/v1/opportunities")
                        .param("profession", "Tailoring")
                        .param("characterId", characterId.toString())
                        .param("scenario", "QUANTITY_WEIGHTED_MEDIAN")
                        .param("inventoryFreshnessInterval", "14")
                        .param("ownedMaterialsOnly", "true")
                        .param("eligibility", "POTENTIAL")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.crafting").isArray())
                .andExpect(jsonPath("$.gathering").isArray())
                .andExpect(jsonPath("$.ownedMaterialsOnly").value(true));

        verify(service).discover("Tailoring", characterId, "QUANTITY_WEIGHTED_MEDIAN",
                "14", true, OpportunityService.EligibilityFilter.POTENTIAL, 10);
    }
}
