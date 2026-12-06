package com.wowcompanion.profitability.api;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.wowcompanion.api.ApiExceptionHandler;
import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.profitability.application.ProfitabilityService;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class ProfitabilityControllerTest {
    @Test
    void getReturnsExactAmountsDefaultsAndExplicitUnknowns() throws Exception {
        EffectiveRecipeRead recipes = mock(EffectiveRecipeRead.class);
        CharacterInventoryRead inventory = mock(CharacterInventoryRead.class);
        MarketSnapshotRead market = mock(MarketSnapshotRead.class);
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        when(recipes.effectiveRecipe("r1")).thenReturn(Optional.of(new EffectiveRecipeRead.Recipe(
                Map.of("id", "r1", "profession", "Mining", "outputItemId", 2L,
                        "outputQuantity", 1),
                List.of(Map.of("itemId", 1L, "quantity", 1)))));
        when(market.marketScope()).thenReturn(new MarketScope("US", "Normal", "Alliance"));
        when(market.publishedSnapshot(1)).thenReturn(Optional.empty());
        when(market.publishedSnapshot(2)).thenReturn(Optional.of(Map.of(
                "minimumCopper", 100L, "observedAt", now, "provenance", "TK")));
        var service = new ProfitabilityService(recipes, inventory, market,
                Clock.fixed(now, ZoneOffset.UTC));
        var mvc = standaloneSetup(new ProfitabilityController(service))
                .setControllerAdvice(new ApiExceptionHandler()).build();

        mvc.perform(get("/api/v1/profitability/recipes/r1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scenario").value("LOWEST_ASK"))
                .andExpect(jsonPath("$.batches").value(1))
                .andExpect(jsonPath("$.policy.feeRounding").value("FLOOR_WHOLE_COPPER"))
                .andExpect(jsonPath("$.policy.depositLossesIncluded").value(false))
                .andExpect(jsonPath("$.calculation.grossOutputValue.value").value("100"))
                .andExpect(jsonPath("$.calculation.auctionFee.value").value("5"))
                .andExpect(jsonPath("$.calculation.buyAllAcquisitionCost.value").doesNotExist())
                .andExpect(jsonPath("$.calculation.buyAllAcquisitionCost.reasons[0]")
                        .value("MARKET_PRICE_UNKNOWN"));
        mvc.perform(get("/api/v1/profitability/recipes/r1").param("batches", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("PROFITABILITY_REQUEST_INVALID"));
        verifyNoInteractions(inventory);
    }
}
