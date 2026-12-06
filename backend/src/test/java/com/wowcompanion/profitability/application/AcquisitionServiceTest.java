package com.wowcompanion.profitability.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.character.application.CharacterProfessionRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AcquisitionServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private final EffectiveRecipeRead recipes = mock(EffectiveRecipeRead.class);
    private final CharacterInventoryRead inventory = mock(CharacterInventoryRead.class);
    private final CharacterProfessionRead professions = mock(CharacterProfessionRead.class);
    private final MarketSnapshotRead market = mock(MarketSnapshotRead.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ProfitabilityService profitability = new ProfitabilityService(recipes, inventory, market, clock);
    private final AcquisitionService service = new AcquisitionService(
            profitability, recipes, inventory, professions);
    private final UUID character = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(market.marketScope()).thenReturn(new MarketScope("US", "Normal", "Alliance"));
        when(recipes.effectiveRecipe("target")).thenReturn(Optional.of(new EffectiveRecipeRead.Recipe(
                Map.of("profession", "Mining", "outputItemId", 3L, "outputQuantity", 1),
                List.of(Map.of("itemId", 1L, "name", "Bar", "quantity", 2)))));
        when(recipes.effectiveRecipeSummaries()).thenReturn(List.of(
                Map.of("id", "smelt", "name", "Smelt", "profession", "Mining",
                        "outputItemId", 1L, "outputItemName", "Bar",
                        "outputQuantity", 1, "learnedSkill", 10)));
        when(recipes.effectiveRecipeMaterials("smelt")).thenReturn(
                List.of(Map.of("itemId", 2L, "name", "Ore", "quantity", 1)));
        when(inventory.inventoryForCharacter(character)).thenReturn(Map.of(
                1L, new CharacterInventoryRead.Entry(1, NOW.minusSeconds(8 * 86400)),
                2L, new CharacterInventoryRead.Entry(1, NOW)));
        when(professions.professionSkillsForCharacter(character)).thenReturn(Map.of("Mining", 50));
        snapshot(1, 20, 30, NOW);
        snapshot(2, 5, 6, NOW.minusSeconds(7200));
        snapshot(3, 100, 120, NOW);
    }

    @Test
    void calculatesConditionalAlternativesWithoutClaimingRecipeKnowledge() {
        var result = service.calculate("target", 1, "LOWEST_ASK", character, "7");
        assertEquals("40", result.direct().calculation().totalMaterialMarketValue().value());
        assertEquals("20", result.direct().calculation().inventoryCashRequired().value());
        assertEquals("40", result.verified().plan().economicMaterialCost().value());
        assertEquals("20", result.verified().plan().cashRequired().value());
        assertEquals("10", result.conditional().plan().economicMaterialCost().value());
        assertEquals("5", result.conditional().plan().cashRequired().value());
        assertEquals("15", result.conditional().cashSavings().value());
        assertEquals("85", result.conditional().economicProfit().value());
        assertTrue(result.conditional().plan().limitations().contains("RECIPE_KNOWLEDGE_UNKNOWN"));
        assertTrue(result.warnings().containsAll(List.of("MARKET_STALE", "INVENTORY_STALE")));
        verify(professions).professionSkillsForCharacter(character);
    }

    @Test
    void respectsScenarioCharacterAndUnknownInventory() {
        var general = service.calculate("target", 1, "QUANTITY_WEIGHTED_MEDIAN", null, "7");
        assertEquals("60", general.verified().plan().economicMaterialCost().value());
        assertEquals("12", general.conditional().plan().economicMaterialCost().value());
        assertNull(general.conditional().cashSavings().value());
        assertTrue(general.conditional().plan().limitations().contains("INVENTORY_QUANTITY_UNKNOWN"));
        assertTrue(general.conditional().plan().limitations().contains("CHARACTER_SKILL_UNKNOWN"));
        verifyNoInteractions(professions);
        verify(inventory, never()).inventoryForCharacter(null);
    }

    @Test
    void excludesKnownInsufficientSkillAndRetainsOtherCalculations() {
        when(professions.professionSkillsForCharacter(character)).thenReturn(Map.of("Mining", 1));
        var result = service.calculate("target", 1, "LOWEST_ASK", character, "7");
        assertNull(result.conditional());
        assertTrue(result.limitations().contains("CHARACTER_SKILL_BELOW_RECIPE_REQUIREMENT"));
        assertEquals("55", result.verified().economicProfit().value());
    }

    @Test
    void missingMarketTimeStaysUnknownAndCharacterInventoryIsIsolated() {
        when(market.publishedSnapshot(2)).thenReturn(Optional.of(Map.of(
                "minimumCopper", 5L, "quantityWeightedMedianCopper", 6L,
                "provenance", "Auction House TK")));
        UUID other = UUID.randomUUID();
        when(inventory.inventoryForCharacter(other)).thenReturn(Map.of(
                1L, new CharacterInventoryRead.Entry(0, NOW),
                2L, new CharacterInventoryRead.Entry(0, NOW)));
        when(professions.professionSkillsForCharacter(other)).thenReturn(Map.of("Mining", 50));
        var result = service.calculate("target", 1, "LOWEST_ASK", other, "7");
        assertEquals("10", result.conditional().plan().cashRequired().value());
        assertTrue(result.warnings().contains("MARKET_OBSERVATION_TIME_UNKNOWN"));
        assertEquals("UNKNOWN", result.items().stream().filter(item -> item.itemId() == 2)
                .findFirst().orElseThrow().market().freshness().name());
    }

    private void snapshot(long id, long ask, long median, Instant observed) {
        when(market.publishedSnapshot(id)).thenReturn(Optional.of(Map.of(
                "minimumCopper", ask, "quantityWeightedMedianCopper", median,
                "observedAt", observed, "provenance", "Auction House TK")));
    }
}
