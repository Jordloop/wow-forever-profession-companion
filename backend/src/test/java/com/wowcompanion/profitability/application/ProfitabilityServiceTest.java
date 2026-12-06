package com.wowcompanion.profitability.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProfitabilityServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private final EffectiveRecipeRead recipes = mock(EffectiveRecipeRead.class);
    private final CharacterInventoryRead inventory = mock(CharacterInventoryRead.class);
    private final MarketSnapshotRead market = mock(MarketSnapshotRead.class);
    private final ProfitabilityService service = new ProfitabilityService(
            recipes, inventory, market, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID character = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(market.marketScope()).thenReturn(new MarketScope("US", "Normal", "Alliance"));
        when(market.currentCoverage()).thenReturn(Map.of("mappingComplete", false, "unresolvedItems", 255));
        when(recipes.effectiveRecipe("bronze")).thenReturn(Optional.of(new EffectiveRecipeRead.Recipe(
                Map.of("id", "bronze", "profession", "Mining", "outputItemId", 3L,
                        "outputItemName", "Bronze", "outputQuantity", 2),
                List.of(Map.of("itemId", 1L, "name", "Copper", "quantity", 1,
                                "effectiveFields", Map.of("quantity", "MANUAL")),
                        Map.of("itemId", 2L, "name", "Tin", "quantity", 1)))));
        when(inventory.inventoryForCharacter(character)).thenReturn(Map.of(
                1L, new CharacterInventoryRead.Entry(1, NOW.minusSeconds(8 * 86400)),
                2L, new CharacterInventoryRead.Entry(0, NOW)));
        when(market.publishedSnapshot(1)).thenReturn(Optional.of(snapshot(115L, 120L, NOW.minusSeconds(7200))));
        when(market.publishedSnapshot(2)).thenReturn(Optional.of(snapshot(215L, 220L, NOW)));
        when(market.publishedSnapshot(3)).thenReturn(Optional.of(snapshot(190L, 200L, NOW)));
    }

    @Test
    void scenariosUseEffectiveQuantitiesAndFlagStaleData() {
        var ask = service.calculate("bronze", 1, "LOWEST_ASK", character, "7");
        assertEquals("31", ask.calculation().economicProfit().value());
        assertEquals("215", ask.calculation().inventoryCashRequired().value());
        assertEquals(Map.of("quantity", "MANUAL"), ask.materials().get(0).effectiveFields());
        assertEquals(EconomicPolicy.Freshness.STALE, ask.materials().get(0).market().freshness());
        assertEquals(EconomicPolicy.Freshness.STALE, ask.materials().get(0).inventory().freshness());
        assertTrue(ask.warnings().containsAll(List.of("MARKET_STALE", "INVENTORY_STALE",
                "MARKET_MAPPING_INCOMPLETE")));
        var median = service.calculate("bronze", 1, "QUANTITY_WEIGHTED_MEDIAN", character, "disabled");
        assertEquals("40", median.calculation().economicProfit().value());
        assertEquals(EconomicPolicy.Freshness.DISABLED, median.materials().get(0).inventory().freshness());
        verify(recipes, times(2)).effectiveRecipe("bronze");
        verify(inventory, times(2)).inventoryForCharacter(character);
        verifyNoMoreInteractions(recipes, inventory);
    }

    @Test
    void missingAndNullSnapshotsRemainUnknownWithoutAffectingKnownFields() {
        when(market.publishedSnapshot(1)).thenReturn(Optional.empty());
        when(market.publishedSnapshot(2)).thenReturn(Optional.of(snapshot(null, 220L, null)));
        var result = service.calculate("bronze", 1, "LOWEST_ASK", character, "7");
        assertEquals("SNAPSHOT_UNAVAILABLE_OR_UNMAPPED", result.materials().get(0).market().availability());
        assertEquals("PRICE_UNKNOWN", result.materials().get(1).market().availability());
        assertEquals(EconomicPolicy.Freshness.UNKNOWN, result.materials().get(1).market().freshness());
        assertNull(result.calculation().buyAllAcquisitionCost().value());
        assertEquals("361", result.calculation().netSaleProceeds().value());
        assertTrue(result.warnings().contains("MARKET_OBSERVATION_TIME_UNKNOWN"));
    }

    @Test
    void noCharacterAndDistinctCharactersDoNotShareInventory() {
        UUID other = UUID.randomUUID();
        when(inventory.inventoryForCharacter(other)).thenReturn(Map.of(
                1L, new CharacterInventoryRead.Entry(0, null),
                2L, new CharacterInventoryRead.Entry(0, NOW)));
        var general = service.calculate("bronze", 1, "LOWEST_ASK", null, "7");
        assertEquals("330", general.calculation().buyAllAcquisitionCost().value());
        assertNull(general.calculation().inventoryCashRequired().value());
        var another = service.calculate("bronze", 1, "LOWEST_ASK", other, "7");
        assertEquals("330", another.calculation().inventoryCashRequired().value());
        assertTrue(another.warnings().contains("INVENTORY_UPDATE_TIME_UNKNOWN"));
        verify(inventory, never()).inventoryForCharacter(null);
    }

    @Test
    void rejectsInvalidInputsAndQualifiesUnsupportedActivities() {
        assertThrows(InvalidRequestException.class,
                () -> service.calculate("bronze", 0, "LOWEST_ASK", null, "7"));
        assertThrows(InvalidRequestException.class,
                () -> service.calculate("bronze", 1, "OTHER", null, "7"));
        assertThrows(InvalidRequestException.class,
                () -> service.calculate("bronze", 1, "LOWEST_ASK", null, "2"));
        when(recipes.effectiveRecipe("gathering")).thenReturn(Optional.empty());
        var unsupported = service.calculate("gathering", 1, "LOWEST_ASK", null, "7");
        assertEquals("UNAVAILABLE", unsupported.availability());
        assertNull(unsupported.calculation());
    }

    @Test
    void incompleteMaterialIdentityDoesNotFabricateCostsOrSuppressOutput() {
        when(recipes.effectiveRecipe("bronze")).thenReturn(Optional.of(new EffectiveRecipeRead.Recipe(
                Map.of("profession", "Mining", "outputItemId", 3L, "outputQuantity", 2),
                List.of(Map.of("name", "Unknown material", "quantity", 1)))));
        var result = service.calculate("bronze", 1, "LOWEST_ASK", null, "7");
        assertEquals("361", result.calculation().netSaleProceeds().value());
        assertNull(result.calculation().economicProfit().value());
        assertTrue(result.calculation().buyAllAcquisitionCost().reasons()
                .contains("MATERIAL_REFERENCE_INCOMPLETE"));
    }

    private static Map<String, Object> snapshot(Long minimum, Long median, Instant observed) {
        Map<String, Object> result = new HashMap<>();
        result.put("minimumCopper", minimum);
        result.put("quantityWeightedMedianCopper", median);
        result.put("observedAt", observed);
        result.put("retrievedAt", NOW);
        result.put("provenance", "TK");
        return result;
    }
}
