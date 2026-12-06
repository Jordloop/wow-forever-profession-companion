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
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OpportunityServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final String CRAFTING = "tailor-cloak";
    private static final String INTERMEDIATE = "spin-cloth";
    private static final long CLOTH = 101;
    private static final long COTTON = 102;
    private static final long CLOAK = 103;

    private final EffectiveRecipeRead recipes = mock(EffectiveRecipeRead.class);
    private final ReferenceEffectiveRead references = mock(ReferenceEffectiveRead.class);
    private final CharacterInventoryRead inventory = mock(CharacterInventoryRead.class);
    private final CharacterProfessionRead professions = mock(CharacterProfessionRead.class);
    private final MarketSnapshotRead market = mock(MarketSnapshotRead.class);
    private final UUID characterId = UUID.randomUUID();
    private final ProfitabilityService profitability = new ProfitabilityService(
            recipes, inventory, market, Clock.fixed(NOW, ZoneOffset.UTC));
    private final AcquisitionService acquisition = new AcquisitionService(
            profitability, recipes, inventory, professions);
    private final HistoricalProfitabilityService historicalProfitability =
            new HistoricalProfitabilityService(market);
    private final OpportunityService service = new OpportunityService(
            recipes, references, professions, profitability, acquisition, historicalProfitability);

    @BeforeEach
    void setUp() {
        when(market.marketScope()).thenReturn(new MarketScope("US", "Normal", "Alliance"));
        when(market.currentCoverage()).thenReturn(Map.of(
                "mappingComplete", false, "unresolvedItems", 4));
        when(market.historyForAnalytics(anySet(), any(), any(), any())).thenReturn(List.of());
        when(recipes.effectiveRecipeSummaries()).thenReturn(List.of(
                recipe(CRAFTING, "Tailoring", CLOAK, "Cloak", 20),
                recipe(INTERMEDIATE, "Tailoring", CLOTH, "Cloth", 1),
                recipe("loss-recipe", "Tailoring", 105, "Loss Recipe", 10),
                unverifiedRecipe("rune-cloak", "Runecrafting", 104, "Rune Cloak", 10)));
        when(recipes.effectiveRecipeMaterials(CRAFTING)).thenReturn(List.of(
                Map.of("itemId", CLOTH, "name", "Cloth", "quantity", 2)));
        when(recipes.effectiveRecipeMaterials(INTERMEDIATE)).thenReturn(List.of(
                Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));
        when(recipes.effectiveRecipeMaterials("rune-cloak")).thenReturn(List.of(
                Map.of("itemId", 999L, "name", "Unknown Thread", "quantity", 4)));
        when(recipes.effectiveRecipeMaterials("loss-recipe")).thenReturn(List.of(
                Map.of("itemId", COTTON, "name", "Cotton", "quantity", 10)));
        when(references.professionReference("")).thenReturn(List.of(
                gathering("Herbalism", "201", "Silverleaf", 1, "ELIGIBLE", true),
                gathering("Herbalism", "202", "Earthroot", 5, "UNKNOWN", false)));
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of(
                "Tailoring", 100, "Runecrafting", 100, "Herbalism", 20));
        when(inventory.inventoryForCharacter(characterId)).thenReturn(Map.of(
                COTTON, new CharacterInventoryRead.Entry(2, NOW)));
        snapshot(CLOTH, 20L, 24L, NOW.minusSeconds(60));
        snapshot(COTTON, 1L, 2L, NOW.minusSeconds(60));
        snapshot(CLOAK, 100L, 110L, NOW.minusSeconds(3 * 3600));
        snapshot(104, 40L, 50L, NOW.minusSeconds(60));
        snapshot(105, 2L, 2L, NOW.minusSeconds(60));
        snapshot(201, 15L, 19L, NOW.minusSeconds(60));
    }

    @Test
    void discoversSyntheticCraftingOnlyProfessionAndRanksDeterministically() {
        var result = service.discover(null, null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);

        assertEquals(List.of("Herbalism", "Runecrafting", "Tailoring"), result.availableProfessions());
        assertEquals(List.of(CRAFTING, INTERMEDIATE, "loss-recipe", "rune-cloak"),
                result.crafting().stream().map(OpportunityService.CraftingOpportunity::recipeId).toList());
        assertEquals("INCOMPLETE", result.crafting().getLast().profitabilityStatus());
        assertEquals("EVALUATED", result.crafting().getLast().acquisitionEvaluationStatus());
        assertTrue(result.limitations().contains("RECIPE_KNOWLEDGE_UNKNOWN"));
        assertTrue(result.warnings().contains("MARKET_MAPPING_INCOMPLETE"));
        assertTrue(result.warnings().contains("MARKET_STALE"));
        assertEquals(1, result.gathering().get(0).rank());
        verify(recipes, times(1)).effectiveRecipeSummaries();
    }

    @Test
    void filtersByProfessionAndUsesKnownOwnedMaterialsThroughIntermediateCrafting() {
        var result = service.discover(
                "Tailoring", characterId, "LOWEST_ASK", "7", true, 50);

        assertEquals(List.of(CRAFTING, INTERMEDIATE, "loss-recipe"), result.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
        var opportunity = result.crafting().getFirst();
        assertEquals("CONFIRMED", opportunity.eligibility());
        assertEquals("UNKNOWN", opportunity.recipeKnowledge());
        assertEquals("CONDITIONAL", opportunity.executionStatus());
        assertTrue(opportunity.canUseOwnedMaterials());
        assertEquals("MATCH", opportunity.ownedMaterialStatus());
        assertEquals("EVALUATED", opportunity.acquisitionEvaluationStatus());
        assertEquals("55", opportunity.economicProfitPerCraft().value());
        assertNull(opportunity.inventoryCashRequired().value());
        assertNotNull(opportunity.acquisition().verified());
        assertNotNull(opportunity.acquisition().conditional());
        assertTrue(opportunity.acquisition().references().stream()
                .anyMatch(reference -> INTERMEDIATE.equals(reference.recipeId())));
        verify(recipes, times(1)).effectiveRecipeMaterials(INTERMEDIATE);
        assertTrue(result.ownedMaterialSearchComplete());
    }

    @Test
    void preservesConditionalEligibilityUnknownInventoryAndIncompleteEconomics() {
        when(inventory.inventoryForCharacter(characterId)).thenReturn(Map.of());
        var result = service.discover(
                "Runecrafting", characterId, "QUANTITY_WEIGHTED_MEDIAN", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);

        var opportunity = result.crafting().getFirst();
        assertEquals("CONDITIONAL", opportunity.eligibility());
        assertEquals("INCOMPLETE", opportunity.profitabilityStatus());
        assertNull(opportunity.economicProfitPerCraft().value());
        assertTrue(opportunity.economicProfitPerCraft().reasons().contains("MARKET_PRICE_UNKNOWN"));
        assertEquals("UNKNOWN", opportunity.ownedMaterialStatus());
        assertTrue(opportunity.direct().warnings().contains("MARKET_MAPPING_INCOMPLETE"));
        assertEquals(EconomicPolicy.PricingScenario.QUANTITY_WEIGHTED_MEDIAN, result.scenario());
    }

    @Test
    void gatheringRankingUsesRequestedPriceAndKeepsUnknownValuesLast() {
        var result = service.discover(
                "Herbalism", null, "QUANTITY_WEIGHTED_MEDIAN", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);

        assertEquals(List.of("201", "202"), result.gathering().stream()
                .map(OpportunityService.GatheringOpportunity::itemId).toList());
        assertEquals(19L, result.gathering().getFirst().marketPrice().unitCopper());
        assertEquals("UNKNOWN", result.gathering().getFirst().eligibility());
        assertNull(result.gathering().getLast().marketPrice().unitCopper());
        assertEquals("INCOMPLETE", result.gathering().getLast().marketValueStatus());
    }

    @Test
    void marksKnownInsufficientSkillIneligibleAndSortsProfitTiesById() {
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of(
                "Tailoring", 1, "Runecrafting", 100, "Herbalism", 20));
        var ineligible = service.discover(
                "Tailoring", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50)
                .crafting().stream()
                .filter(item -> CRAFTING.equals(item.recipeId()))
                .findFirst().orElseThrow();
        assertEquals("INELIGIBLE", ineligible.eligibility());
        assertEquals("INELIGIBLE", ineligible.executionStatus());

        when(recipes.effectiveRecipeSummaries()).thenReturn(List.of(
                recipe("tie-z", "Tailoring", 106, "Tie Z", 1),
                recipe("tie-a", "Tailoring", 107, "Tie A", 1)));
        when(recipes.effectiveRecipeMaterials("tie-z")).thenReturn(List.of(
                Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));
        when(recipes.effectiveRecipeMaterials("tie-a")).thenReturn(List.of(
                Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));
        snapshot(106, 20L, 20L, NOW.minusSeconds(60));
        snapshot(107, 20L, 20L, NOW.minusSeconds(60));

        var ties = service.discover(null, null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);
        assertEquals(List.of("tie-a", "tie-z"), ties.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
    }

    @Test
    void rejectsUnsupportedLimitAndKeepsKnownLossSeparateFromUnknownEstimate() {
        assertThrows(InvalidRequestException.class,
                () -> service.discover(null, null, "LOWEST_ASK", "7", false, 101));
        var result = service.discover(null, null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);
        assertEquals("PROFITABLE", result.crafting().get(1).profitabilityStatus());
        assertEquals("UNPROFITABLE", result.crafting().get(2).profitabilityStatus());
        assertEquals("INCOMPLETE", result.crafting().getLast().profitabilityStatus());
        assertEquals("EVALUATED", result.crafting().getLast().acquisitionEvaluationStatus());
    }

    @Test
    void capsCandidatesByRecipeIdAndMarksTheRankingPartial() {
        List<Map<String, Object>> candidates = java.util.stream.IntStream.range(0, 301)
                .mapToObj(index -> recipe("candidate-" + String.format("%03d", index),
                        "Tailoring", 10000L + index, "Candidate " + index, 1))
                .toList();
        when(recipes.effectiveRecipeSummaries()).thenReturn(candidates);
        for (Map<String, Object> candidate : candidates) {
            when(recipes.effectiveRecipeMaterials(candidate.get("id").toString())).thenReturn(
                    List.of(Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));
        }

        var result = service.discover("Tailoring", null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 100);

        assertTrue(result.candidateLimitReached());
        assertTrue(result.resultsTruncated());
        assertTrue(result.limitations().contains("CRAFTING_CANDIDATE_LIMIT_REACHED"));
        assertEquals("candidate-000", result.crafting().getFirst().recipeId());
        assertEquals("candidate-099", result.crafting().getLast().recipeId());
        assertTrue(result.crafting().stream()
                .noneMatch(candidate -> "candidate-300".equals(candidate.recipeId())));
        verify(recipes, times(1)).effectiveRecipeSummaries();
    }

    @Test
    void filtersKnownSkillGapsBeforeCandidateLimitAndReportsMissingCharacter() {
        List<Map<String, Object>> candidates = java.util.stream.IntStream.range(0, 301)
                .mapToObj(index -> recipe("candidate-" + String.format("%03d", index),
                        "Tailoring", 20000L + index, "Candidate " + index,
                        index == 300 ? 0 : 1))
                .toList();
        when(recipes.effectiveRecipeSummaries()).thenReturn(candidates);
        for (Map<String, Object> candidate : candidates) {
            when(recipes.effectiveRecipeMaterials(candidate.get("id").toString())).thenReturn(
                    List.of(Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));
        }
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of("Tailoring", 0));

        var available = service.discover("Tailoring", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 100);

        assertEquals(List.of("candidate-300"), available.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
        assertFalse(available.candidateLimitReached());

        when(recipes.effectiveRecipeSummaries()).thenReturn(
                List.of(recipe(CRAFTING, "Tailoring", CLOAK, "Cloak", 20)));
        var withoutCharacter = service.discover("Tailoring", null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.ALL, 50);
        assertEquals("UNKNOWN", withoutCharacter.crafting().getFirst().eligibility());
        assertEquals(List.of("CHARACTER_NOT_SELECTED"),
                withoutCharacter.crafting().getFirst().eligibilityReasons());
        assertEquals(OpportunityService.EligibilityFilter.ALL,
                withoutCharacter.eligibilityFilter());
    }

    @Test
    void availableRequiresVerifiedSkillAndManualGatheringStatusCannotOverrideSkillGap() {
        when(recipes.effectiveRecipeSummaries()).thenReturn(List.of(
                recipe("verified-skill", "Tailoring", 301, "Verified", 20),
                unverifiedRecipe("unverified-skill", "Tailoring", 302, "Unverified", 0),
                recipeWithUnknownSkill("unknown-skill", "Tailoring", 303, "Unknown")));
        when(references.professionReference("")).thenReturn(List.of(
                gathering("Mining", "2770", "Copper Ore", 65, "ELIGIBLE", false),
                gathering("Mining", "2772", "Copper Vein", 1, "ELIGIBLE", false),
                gatheringWithUnverifiedSkill("Mining", "2771", "Tin Ore",
                        null, "ELIGIBLE", false)));
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of(
                "Tailoring", 100, "Mining", 1));

        var available = service.discover(null, characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 50);
        var potential = service.discover(null, characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.POTENTIAL, 50);
        var withoutCharacter = service.discover(null, null, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 50);

        assertEquals(List.of("verified-skill"), available.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
        assertEquals(List.of("2772"), available.gathering().stream()
                .map(OpportunityService.GatheringOpportunity::itemId).toList());
        assertEquals(List.of("GATHERING_ELIGIBILITY_UNCONFIRMED"),
                available.gathering().getFirst().eligibilityReasons());
        assertTrue(potential.crafting().stream()
                .anyMatch(item -> "unverified-skill".equals(item.recipeId())));
        assertTrue(potential.crafting().stream()
                .anyMatch(item -> "unknown-skill".equals(item.recipeId())));
        assertEquals(3, potential.gathering().size());
        assertEquals(List.of("CHARACTER_SKILL_BELOW_GATHERING_REQUIREMENT"),
                potential.gathering().stream().filter(item -> "2770".equals(item.itemId()))
                        .findFirst().orElseThrow().eligibilityReasons());
        assertEquals(List.of("GATHERING_SKILL_REQUIREMENT_UNKNOWN"),
                potential.gathering().stream().filter(item -> "2771".equals(item.itemId()))
                        .findFirst().orElseThrow().eligibilityReasons());
        assertTrue(withoutCharacter.crafting().isEmpty());
        assertTrue(withoutCharacter.gathering().isEmpty());
    }

    @Test
    void acceptsUserConfirmedSkillEvidenceAsVerified() {
        String recipeId = "user-confirmed-skill";
        when(recipes.effectiveRecipeSummaries()).thenReturn(List.of(
                recipeWithSkillStatus(
                        recipeId, "Tailoring", 304, "Confirmed", 20, "USER_CONFIRMED")));
        when(recipes.effectiveRecipeMaterials(recipeId)).thenReturn(List.of(
                Map.of("itemId", COTTON, "name", "Cotton", "quantity", 1)));

        var result = service.discover("Tailoring", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 50);

        assertEquals(List.of(recipeId), result.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
        assertEquals("CONFIRMED", result.crafting().getFirst().eligibility());
    }

    @Test
    void excludesUnverifiedCandidatesBeforeCraftingAndGatheringLimits() {
        List<Map<String, Object>> candidates = java.util.stream.IntStream.range(0, 301)
                .mapToObj(index -> index == 300
                        ? recipe("candidate-300", "Tailoring", 30300, "Verified", 0)
                        : unverifiedRecipe("candidate-" + String.format("%03d", index),
                                "Tailoring", 30000L + index, "Unverified", 0))
                .toList();
        when(recipes.effectiveRecipeSummaries()).thenReturn(candidates);
        when(references.professionReference("")).thenReturn(java.util.stream.IntStream.range(0, 301)
                .mapToObj(index -> index == 300
                        ? gathering("Mining", "30300", "Verified Ore", 0, "ELIGIBLE", false)
                        : gatheringWithUnverifiedSkill("Mining", String.valueOf(30000 + index),
                                "Unverified Ore", 0, "ELIGIBLE", false, false))
                .toList());
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of(
                "Tailoring", 100, "Mining", 100));

        var result = service.discover(null, characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 100);

        assertFalse(result.candidateLimitReached());
        assertEquals(List.of("candidate-300"), result.crafting().stream()
                .map(OpportunityService.CraftingOpportunity::recipeId).toList());
        assertEquals(List.of("30300"), result.gathering().stream()
                .map(OpportunityService.GatheringOpportunity::itemId).toList());
    }

    @Test
    void sellVersusProcessUsesCurrentScenarioInventoryAndVerifiedSkillEligibility() {
        Map<String, Object> recipe = recipe(CRAFTING, "Tailoring", CLOAK, "Cloak", 20);
        when(recipes.effectiveRecipe(CRAFTING)).thenReturn(Optional.of(
                new EffectiveRecipeRead.Recipe(recipe, List.of(
                        Map.of("itemId", CLOTH, "name", "Cloth", "quantity", 1)))));
        when(inventory.inventoryForCharacter(characterId)).thenReturn(Map.of(
                CLOTH, new CharacterInventoryRead.Entry(57, NOW)));
        when(professions.professionSkillsForCharacter(characterId)).thenReturn(Map.of("Tailoring", 100));
        snapshot(CLOTH, 369L, 369L, NOW.minusSeconds(60));
        snapshot(CLOAK, 460L, 460L, NOW.minusSeconds(60));

        var result = service.compareSellVersusProcess(
                CRAFTING, 57, "LOWEST_ASK", characterId, "7");

        assertEquals("CONFIRMED", result.eligibility());
        assertTrue(result.skillRequirementsMet());
        assertEquals("351", result.comparison().sellingInputs().perCraft().value());
        assertEquals("437", result.comparison().processingOutputs().perCraft().value());
        assertEquals("4902", result.comparison().processingAdvantageRequested().value());
        assertEquals("57", result.comparison().ownedCraftsAvailable().value());
    }

    @Test
    void potentialIncludesKnownGatheringSkillGapsAsNonExecutable() {
        when(references.professionReference("")).thenReturn(List.of(
                gathering("Herbalism", "203", "Goldthorn", 50, "ELIGIBLE", true)));

        var potentialCrafting = service.discover("Tailoring", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.POTENTIAL, 50);
        var available = service.discover("Herbalism", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.AVAILABLE, 50);
        var potential = service.discover("Herbalism", characterId, "LOWEST_ASK", "7", false,
                OpportunityService.EligibilityFilter.POTENTIAL, 50);

        assertTrue(potentialCrafting.crafting().stream()
                .anyMatch(item -> CRAFTING.equals(item.recipeId())));
        assertTrue(potentialCrafting.crafting().stream()
                .allMatch(item -> "CONDITIONAL".equals(item.executionStatus())));
        assertTrue(available.gathering().isEmpty());
        assertEquals(1, potential.gathering().size());
        assertEquals("INELIGIBLE", potential.gathering().getFirst().eligibility());
        assertEquals(OpportunityService.EligibilityFilter.POTENTIAL, potential.eligibilityFilter());
    }

    @Test
    void capsAcquisitionEvaluationAndReportsIncompleteOwnedMaterialSearch() {
        List<Map<String, Object>> candidates = java.util.stream.IntStream.range(0, 51)
                .mapToObj(index -> recipe("batch-" + String.format("%02d", index),
                        "Tailoring", 1000L + index, "Batch " + index, 1))
                .toList();
        when(recipes.effectiveRecipeSummaries()).thenReturn(candidates);
        for (Map<String, Object> candidate : candidates) {
            when(recipes.effectiveRecipeMaterials(candidate.get("id").toString())).thenReturn(
                    List.of(Map.of("itemId", 9000L, "name", "Thread", "quantity", 1)));
        }
        when(inventory.inventoryForCharacter(characterId)).thenReturn(Map.of(
                9000L, new CharacterInventoryRead.Entry(1, NOW)));

        var result = service.discover(null, characterId, "LOWEST_ASK", "7", true, 100);

        assertFalse(result.acquisitionEvaluationComplete());
        assertFalse(result.ownedMaterialSearchComplete());
        assertFalse(result.candidateLimitReached());
        assertTrue(result.resultsTruncated());
        assertTrue(result.limitations().contains("OWNED_MATERIAL_SEARCH_INCOMPLETE"));
        assertEquals("EVALUATED", result.crafting().get(0).acquisitionEvaluationStatus());
        assertNotNull(result.crafting().get(0).acquisition());
        assertEquals("NOT_EVALUATED_LIMIT",
                result.crafting().getLast().acquisitionEvaluationStatus());
        assertNull(result.crafting().getLast().acquisition());
        verify(recipes, times(1)).effectiveRecipeSummaries();
    }

    private void snapshot(long itemId, Long ask, Long median, Instant observedAt) {
        when(market.publishedSnapshot(itemId)).thenReturn(Optional.of(Map.of(
                "minimumCopper", ask,
                "quantityWeightedMedianCopper", median,
                "observedAt", observedAt,
                "retrievedAt", NOW,
                "provenance", "Fixture")));
    }

    private static Map<String, Object> recipe(
            String id, String profession, long outputItemId, String name, int learnedSkill) {
        return recipe(id, profession, outputItemId, name, learnedSkill, true);
    }

    private static Map<String, Object> unverifiedRecipe(
            String id, String profession, long outputItemId, String name, int learnedSkill) {
        return recipe(id, profession, outputItemId, name, learnedSkill, false);
    }

    private static Map<String, Object> recipe(
            String id, String profession, long outputItemId, String name, int learnedSkill,
            boolean verified) {
        return Map.of(
                "id", id,
                "profession", profession,
                "name", name,
                "outputItemId", outputItemId,
                "outputItemName", name,
                "outputQuantity", 1,
                "learnedSkill", learnedSkill,
                "effectiveFields", Map.of(
                        "learnedSkill", verified
                                ? verifiedField(learnedSkill)
                                : unverifiedField(learnedSkill)));
    }

    private static Map<String, Object> recipeWithSkillStatus(
            String id,
            String profession,
            long outputItemId,
            String name,
            int learnedSkill,
            String verificationStatus) {
        Map<String, Object> fields = new java.util.LinkedHashMap<>(
                recipe(id, profession, outputItemId, name, learnedSkill));
        fields.put("effectiveFields", Map.of(
                "learnedSkill", verifiedField(learnedSkill, verificationStatus)));
        return fields;
    }

    private static Map<String, Object> recipeWithUnknownSkill(
            String id, String profession, long outputItemId, String name) {
        Map<String, Object> fields = new java.util.LinkedHashMap<>();
        fields.put("id", id);
        fields.put("profession", profession);
        fields.put("name", name);
        fields.put("outputItemId", outputItemId);
        fields.put("outputItemName", name);
        fields.put("outputQuantity", 1);
        fields.put("learnedSkill", null);
        fields.put("effectiveFields", Map.of("learnedSkill", unverifiedField(0)));
        return fields;
    }

    private static Map<String, Object> gathering(
            String profession, String itemId, String name, int minimumSkill,
            String eligibility, boolean verified) {
        return gatheringWithUnverifiedSkill(
                profession, itemId, name, minimumSkill, eligibility, verified, true);
    }

    private static Map<String, Object> gatheringWithUnverifiedSkill(
            String profession, String itemId, String name, Integer minimumSkill,
            String eligibility, boolean eligibilityVerified) {
        return gatheringWithUnverifiedSkill(
                profession, itemId, name, minimumSkill, eligibility, eligibilityVerified, false);
    }

    private static Map<String, Object> gatheringWithUnverifiedSkill(
            String profession, String itemId, String name, Integer minimumSkill,
            String eligibility, boolean eligibilityVerified, boolean skillVerified) {
        Map<String, Object> fields = new java.util.LinkedHashMap<>();
        fields.put("profession", profession);
        fields.put("subjectType", "gathering");
        fields.put("subjectKey", itemId);
        fields.put("displayName", name);
        fields.put("minimumSkill", minimumSkill);
        fields.put("eligibilityStatus", eligibility);
        fields.put("fields", Map.of(
                "minimumSkill", skillVerified
                                ? verifiedField(minimumSkill)
                                : unverifiedField(minimumSkill == null ? 0 : minimumSkill),
                "eligibilityStatus", eligibilityVerified
                                ? verifiedField(eligibility)
                                : unverifiedField(eligibility)));
        return fields;
    }

    private static ReferenceEffectiveRead.FieldValue verifiedField(Object value) {
        return verifiedField(value, "FOREVER_VERIFIED");
    }

    private static ReferenceEffectiveRead.FieldValue verifiedField(
            Object value, String verificationStatus) {
        return new ReferenceEffectiveRead.FieldValue(
                value, List.of(), List.of(), value, "PRIMARY_SOURCE", verificationStatus,
                "Fixture", "Fixture", NOW, NOW, null, null, null, null, false);
    }

    private static ReferenceEffectiveRead.FieldValue unverifiedField(Object value) {
        return new ReferenceEffectiveRead.FieldValue(
                value, List.of(), List.of(), value, "PRIMARY_SOURCE", "UNVERIFIED",
                "Fixture", "Fixture", NOW, NOW, null, null, null, null, false);
    }
}
