package com.wowcompanion.profitability.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.catalog.application.CatalogService;
import com.wowcompanion.catalog.persistence.CatalogRepository;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.reference.application.CanonicalReferenceIdentity;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.reference.application.ReferenceService;
import com.wowcompanion.reference.application.ReferenceSubjectLookup;
import com.wowcompanion.reference.persistence.ReferenceRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class EffectiveReferenceProfitabilityTest {
    @Test
    void realEffectiveResolutionAppliesManualOutputAndMaterialCorrections() {
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        CatalogRepository catalogRepository = mock(CatalogRepository.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        ReferenceRepository referenceRepository = mock(ReferenceRepository.class);
        ReferenceService references = new ReferenceService(
                referenceRepository, mock(ReferenceSubjectLookup.class));
        CatalogService catalog = new CatalogService(catalogRepository, catalogLookup, references);
        when(catalogRepository.searchRecipes("")).thenReturn(List.of(Map.of(
                "id", "recipe", "profession", "Mining", "name", "Smelt",
                "outputItemId", 2L, "outputQuantity", 1, "sourceProvider", "FOREVERDB",
                "provenance", "ForeverDB.net", "retrievedAt", now)));
        when(catalogRepository.recipeMaterials("recipe")).thenReturn(List.of(Map.of(
                "recipeId", "recipe", "profession", "Mining", "itemId", 1L,
                "name", "Ore", "quantity", 1, "sourceProvider", "FOREVERDB",
                "provenance", "ForeverDB.net", "retrievedAt", now)));
        when(catalogLookup.findByCanonicalIds(Set.of(2L))).thenReturn(Map.of(
                2L, new CatalogLookup.Item(20L, 2L, "Bar")));
        when(referenceRepository.correctionValues(anyList())).thenAnswer(invocation -> {
            List<ReferenceEffectiveRead.Identity> identities = invocation.getArgument(0);
            if (identities.stream().anyMatch(identity -> "recipe_material".equals(identity.subjectType()))) {
                return List.of(correction("recipe_material",
                        CanonicalReferenceIdentity.recipeMaterialContext("recipe"), "1", "quantity", "3"));
            }
            return List.of(correction("recipe", "", "recipe", "outputQuantity", "2"));
        });
        MarketSnapshotRead market = mock(MarketSnapshotRead.class);
        when(market.marketScope()).thenReturn(new MarketScope("US", "Normal", "Alliance"));
        when(market.publishedSnapshot(1)).thenReturn(Optional.of(
                Map.of("minimumCopper", 10L, "observedAt", now, "provenance", "TK")));
        when(market.publishedSnapshot(2)).thenReturn(Optional.of(
                Map.of("minimumCopper", 25L, "observedAt", now, "provenance", "TK")));
        var service = new ProfitabilityService(catalog, mock(CharacterInventoryRead.class),
                market, Clock.fixed(now, ZoneOffset.UTC));

        var result = service.calculate("recipe", 1, "LOWEST_ASK", null, "7");
        assertEquals("3", result.calculation().materials().getFirst().required().value());
        assertEquals("2", result.calculation().outputs().getFirst().quantity().value());
        assertEquals("30", result.calculation().buyAllAcquisitionCost().value());
        assertEquals("18", result.calculation().economicProfit().value());
    }

    private static Map<String, Object> correction(
            String subjectType, String context, String key, String field, String value) {
        return Map.of("id", 1L, "profession", "Mining", "subjectType", subjectType,
                "contextKey", context, "subjectKey", key, "fieldName", field,
                "correctedValue", value, "verificationStatus", "UNVERIFIED");
    }
}
