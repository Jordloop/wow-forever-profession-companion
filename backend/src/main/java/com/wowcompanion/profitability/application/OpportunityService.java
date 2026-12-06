package com.wowcompanion.profitability.application;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterProfessionRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.profitability.domain.ProcessingCalculator;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OpportunityService {
    private static final int MAX_CANDIDATES = 300;
    private static final int MAX_ACQUISITION_EVALUATIONS = 50;
    private static final int MAX_RESULTS = 100;
    private static final String RECIPE_KNOWLEDGE_UNKNOWN = "RECIPE_KNOWLEDGE_UNKNOWN";

    public enum EligibilityFilter {
        AVAILABLE,
        POTENTIAL,
        ALL;

        public static EligibilityFilter fromRequest(String value) {
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw new InvalidRequestException("OPPORTUNITY_ELIGIBILITY_FILTER_INVALID",
                        "The opportunity eligibility filter is not supported.");
            }
        }
    }

    public record AcquisitionDetails(
            AcquisitionService.PlanView verified,
            AcquisitionService.PlanView conditional,
            List<AcquisitionService.ItemContext> items,
            List<AcquisitionService.RecipeReference> references,
            List<String> limitations,
            List<String> warnings,
            String selectionPolicy) {}

    public record CraftingOpportunity(
            int rank,
            String recipeId,
            String profession,
            String name,
            Long outputItemId,
            String eligibility,
            List<String> eligibilityReasons,
            String recipeKnowledge,
            String executionStatus,
            String profitabilityStatus,
            ProcessingCalculator.Amount economicProfitPerCraft,
            ProcessingCalculator.Amount inventoryCashRequired,
            boolean canUseOwnedMaterials,
            String ownedMaterialStatus,
            String acquisitionEvaluationStatus,
            ProfitabilityService.Response direct,
            AcquisitionDetails acquisition,
            HistoricalProfitabilityService.Estimate historicalProfitability) {}

    public record GatheringOpportunity(
            int rank,
            String profession,
            String itemId,
            String name,
            String eligibility,
            List<String> eligibilityReasons,
            Integer minimumSkill,
            Integer characterSkill,
            String referenceEligibility,
            ProfitabilityService.MarketPrice marketPrice,
            String marketValueStatus,
            HistoricalProfitabilityService.PriceEstimate historicalMarketPrice,
            Map<String, Object> reference) {}

    public record Response(
            Instant calculatedAt,
            UUID characterId,
            EconomicPolicy.PricingScenario scenario,
            EligibilityFilter eligibilityFilter,
            MarketScope marketScope,
            Map<String, Object> mappingCoverage,
            List<String> availableProfessions,
            boolean candidateLimitReached,
            boolean acquisitionEvaluationComplete,
            boolean ownedMaterialSearchComplete,
            boolean resultsTruncated,
            boolean ownedMaterialsOnly,
            List<CraftingOpportunity> crafting,
            List<GatheringOpportunity> gathering,
            List<String> limitations,
            List<String> warnings) {}

    public record SellVersusProcessResponse(
            ProfitabilityService.Response direct,
            ProcessingCalculator.SellVersusProcess comparison,
            String eligibility,
            List<String> eligibilityReasons,
            boolean skillRequirementsMet,
            List<String> limitations) {}

    private static final class CraftCandidate {
        private final String recipeId;
        private final String profession;
        private final String name;
        private final Long outputItemId;
        private final List<Map<String, Object>> materialReferences;
        private final ProfitabilityService.Response direct;
        private final String eligibility;
        private final List<String> eligibilityReasons;
        private final boolean directOwnedMaterial;
        private AcquisitionDetails acquisition;
        private String acquisitionEvaluationStatus = "NOT_EVALUATED_LIMIT";
        private String ownedMaterialStatus;
        private boolean canUseOwnedMaterials;
        private HistoricalProfitabilityService.Estimate historicalProfitability;

        private CraftCandidate(
                String recipeId,
                String profession,
                String name,
                Long outputItemId,
                List<Map<String, Object>> materialReferences,
                ProfitabilityService.Response direct,
                String eligibility,
                List<String> eligibilityReasons) {
            this.recipeId = recipeId;
            this.profession = profession;
            this.name = name;
            this.outputItemId = outputItemId;
            this.materialReferences = List.copyOf(materialReferences);
            this.direct = direct;
            this.eligibility = eligibility;
            this.eligibilityReasons = eligibilityReasons;
            this.directOwnedMaterial = direct.materials().stream()
                    .anyMatch(material -> material.inventory().quantity() != null
                            && material.inventory().quantity() > 0);
            this.canUseOwnedMaterials = directOwnedMaterial;
            this.ownedMaterialStatus = directOwnedMaterial ? "MATCH" : "UNKNOWN";
        }
    }

    private record EligibilityResult(
            String status, List<String> reasons, boolean skillRequirementsMet) {}
    private record CraftSummary(
            Map<String, Object> fields, EligibilityResult eligibility) {}
    private record GatheringCandidate(
            Map<String, Object> reference, EligibilityResult eligibility) {}

    private final EffectiveRecipeRead recipes;
    private final ReferenceEffectiveRead references;
    private final CharacterProfessionRead professions;
    private final ProfitabilityService profitability;
    private final AcquisitionService acquisition;
    private final HistoricalProfitabilityService historicalProfitability;
    private final ProcessingCalculator processingCalculator = new ProcessingCalculator();

    public OpportunityService(
            EffectiveRecipeRead recipes,
            ReferenceEffectiveRead references,
            CharacterProfessionRead professions,
            ProfitabilityService profitability,
            AcquisitionService acquisition,
            HistoricalProfitabilityService historicalProfitability) {
        this.recipes = recipes;
        this.references = references;
        this.professions = professions;
        this.profitability = profitability;
        this.acquisition = acquisition;
        this.historicalProfitability = historicalProfitability;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SellVersusProcessResponse compareSellVersusProcess(
            String recipeId,
            long batches,
            String scenarioValue,
            UUID characterId,
            String inventoryInterval) {
        if (recipeId == null || recipeId.isBlank() || batches < 1) {
            throw new InvalidRequestException("PROFITABILITY_REQUEST_INVALID",
                    "A recipe and positive craft batch count are required.");
        }
        EconomicPolicy.PricingScenario scenario = EconomicPolicy.scenario(scenarioValue);
        EconomicPolicy.validateInventoryInterval(inventoryInterval);
        EffectiveRecipeRead.Recipe recipe = recipes.effectiveRecipe(recipeId).orElse(null);
        ProfitabilityService.EvaluationContext context = profitability.evaluationContext(characterId);
        ProfitabilityService.Response direct = profitability.calculate(
                recipeId, batches, scenario, characterId, inventoryInterval, recipe, context);
        if (recipe == null || direct.calculation() == null) {
            return new SellVersusProcessResponse(direct, null, "UNKNOWN",
                    List.of("RECIPE_OR_ACTIVITY_UNSUPPORTED"), false,
                    List.of("SELL_VERSUS_PROCESS_UNAVAILABLE"));
        }

        String profession = text(recipe.fields().get("profession"));
        Map<String, Integer> skills = characterId == null
                ? Map.of() : professions.professionSkillsForCharacter(characterId);
        EligibilityResult eligibility = craftEligibility(
                recipe, profession, characterId, skills);

        Map<Long, Map<String, Object>> materialReferences = new HashMap<>();
        boolean materialReferenceComplete = !recipe.materials().isEmpty();
        for (Map<String, Object> reference : recipe.materials()) {
            Long itemId = positiveLong(reference.get("itemId"));
            if (itemId == null || materialReferences.putIfAbsent(itemId, reference) != null) {
                materialReferenceComplete = false;
            }
        }
        if (materialReferences.size() != recipe.materials().size()
                || direct.materials().size() != recipe.materials().size()) {
            materialReferenceComplete = false;
        }
        List<ProcessingCalculator.Material> materialInputs = direct.materials().stream()
                .map(material -> {
                    Map<String, Object> reference = materialReferences.get(material.itemId());
                    return new ProcessingCalculator.Material(
                            material.itemId(),
                            reference == null ? null : positiveInteger(reference.get("quantity")),
                            material.inventory().quantity(),
                            material.market().unitCopper());
                })
                .toList();

        Long outputId = positiveLong(recipe.fields().get("outputItemId"));
        Integer outputQuantity = positiveInteger(recipe.fields().get("outputQuantity"));
        ProfitabilityService.OutputContext outputContext = direct.outputs().stream()
                .filter(output -> outputId != null && output.itemId() == outputId)
                .findFirst().orElse(null);
        boolean outputReferenceComplete = outputId != null && outputContext != null;
        List<ProcessingCalculator.Output> outputInputs = outputContext == null
                ? List.of()
                : List.of(new ProcessingCalculator.Output(
                        outputContext.itemId(), outputQuantity, outputContext.market().unitCopper()));
        ProcessingCalculator.SellVersusProcess comparison =
                processingCalculator.compareSellVersusProcess(
                        batches, materialInputs, outputInputs,
                        materialReferenceComplete, outputReferenceComplete);
        Set<String> limitations = new LinkedHashSet<>(direct.reasons());
        limitations.add("SALES_PROBABILITY_UNKNOWN");
        limitations.add("REALIZED_PROFIT_UNKNOWN");
        return new SellVersusProcessResponse(
                direct,
                comparison,
                eligibility.status(),
                eligibility.reasons(),
                eligibility.skillRequirementsMet(),
                List.copyOf(limitations));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Response discover(
            String profession,
            UUID characterId,
            String scenarioValue,
            String inventoryInterval,
            boolean ownedMaterialsOnly,
            int resultLimit) {
        return discover(profession, characterId, scenarioValue, inventoryInterval,
                ownedMaterialsOnly, EligibilityFilter.AVAILABLE, resultLimit);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Response discover(
            String profession,
            UUID characterId,
            String scenarioValue,
            String inventoryInterval,
            boolean ownedMaterialsOnly,
            EligibilityFilter eligibilityFilter,
            int resultLimit) {
        if (resultLimit < 1 || resultLimit > MAX_RESULTS) {
            throw new InvalidRequestException("OPPORTUNITY_LIMIT_INVALID",
                    "The opportunity result limit must be between 1 and 100.");
        }
        if (eligibilityFilter == null) {
            throw new InvalidRequestException("OPPORTUNITY_ELIGIBILITY_FILTER_INVALID",
                    "The opportunity eligibility filter is not supported.");
        }
        EconomicPolicy.PricingScenario scenario = EconomicPolicy.scenario(scenarioValue);
        EconomicPolicy.validateInventoryInterval(inventoryInterval);

        String selectedProfession = profession == null || profession.isBlank()
                ? null : profession.trim();
        List<Map<String, Object>> summaries = recipes.effectiveRecipeSummaries();
        List<Map<String, Object>> gatheringRows = references.professionReference("").stream()
                .filter(row -> "gathering".equals(row.get("subjectType")))
                .sorted(Comparator
                        .comparing((Map<String, Object> row) -> text(row.get("profession")),
                                Comparator.nullsLast(String::compareTo))
                        .thenComparing(row -> positiveLong(row.get("subjectKey")),
                                Comparator.nullsLast(Long::compareTo)))
                .toList();
        Set<String> professionNames = new LinkedHashSet<>();
        summaries.stream().map(row -> text(row.get("profession")))
                .filter(OpportunityService::isNonBlank).forEach(professionNames::add);
        gatheringRows.stream().map(row -> text(row.get("profession")))
                .filter(OpportunityService::isNonBlank).forEach(professionNames::add);
        Map<String, Integer> skills = characterId == null
                ? Map.of() : professions.professionSkillsForCharacter(characterId);
        professionNames.addAll(skills.keySet());
        List<String> availableProfessions = professionNames.stream().sorted().toList();
        ProfitabilityService.EvaluationContext context = profitability.evaluationContext(characterId);
        List<Map<String, Object>> acquisitionSummaries = summaries.stream()
                .sorted(Comparator.comparing(row -> text(row.get("id")),
                        Comparator.nullsLast(String::compareTo))).toList();
        AcquisitionService.OpportunityContext acquisitionContext =
                new AcquisitionService.OpportunityContext(context, skills, new HashMap<>());
        List<CraftSummary> sortedSummaries = summaries.stream()
                .filter(row -> isNonBlank(text(row.get("id"))))
                .filter(row -> selectedProfession == null
                        || selectedProfession.equals(text(row.get("profession"))))
                .map(row -> new CraftSummary(
                        row,
                        craftEligibility(
                                new EffectiveRecipeRead.Recipe(row, List.of()),
                                text(row.get("profession")),
                                characterId,
                                skills)))
                .filter(candidate -> includeEligibility(
                                eligibilityFilter, candidate.eligibility(), true))
                .sorted(Comparator.comparing(candidate -> text(candidate.fields().get("id"))))
                .toList();
        boolean candidateLimitReached = sortedSummaries.size() > MAX_CANDIDATES;
        List<CraftSummary> evaluatedSummaries = sortedSummaries.stream()
                .limit(MAX_CANDIDATES).toList();

        List<CraftCandidate> craftCandidates = new ArrayList<>();
        Set<String> limitations = new LinkedHashSet<>(List.of(
                RECIPE_KNOWLEDGE_UNKNOWN,
                "GATHERING_RATE_UNKNOWN",
                "SALES_PROBABILITY_UNKNOWN",
                "REALIZED_PROFIT_UNKNOWN",
                "OPPORTUNITIES_EVALUATED_INDEPENDENTLY"));
        Set<String> warnings = new LinkedHashSet<>();
        if (context.mappingCoverage() != null
                && Boolean.FALSE.equals(context.mappingCoverage().get("mappingComplete"))) {
            warnings.add("MARKET_MAPPING_INCOMPLETE");
        }
        for (CraftSummary candidateSummary : evaluatedSummaries) {
            Map<String, Object> summary = candidateSummary.fields();
            String recipeId = text(summary.get("id"));
            String selectedProfessionName = text(summary.get("profession"));
            if (!isNonBlank(selectedProfessionName)) continue;
            List<Map<String, Object>> materials = recipes.effectiveRecipeMaterials(recipeId);
            acquisitionContext.recipeMaterials().putIfAbsent(recipeId, materials);
            EffectiveRecipeRead.Recipe recipe = new EffectiveRecipeRead.Recipe(summary, materials);
            ProfitabilityService.Response direct = profitability.calculate(
                    recipeId, 1, scenario, characterId, inventoryInterval, recipe, context);
            EligibilityResult eligibility = candidateSummary.eligibility();
            craftCandidates.add(new CraftCandidate(
                    recipeId,
                    selectedProfessionName,
                    text(summary.get("name")),
                    positiveLong(summary.get("outputItemId")),
                    recipe.materials(),
                    direct,
                    eligibility.status(),
                    eligibility.reasons()));
            warnings.addAll(direct.warnings());
        }
        craftCandidates.sort(craftComparator());

        List<CraftCandidate> acquisitionCandidates = new ArrayList<>(craftCandidates);
        if (ownedMaterialsOnly) {
            acquisitionCandidates.sort(Comparator
                    .comparing((CraftCandidate candidate) -> !candidate.directOwnedMaterial)
                    .thenComparing(craftComparator()));
        }
        int acquisitionCount = Math.min(MAX_ACQUISITION_EVALUATIONS, acquisitionCandidates.size());
        for (int index = 0; index < acquisitionCount; index++) {
            CraftCandidate candidate = acquisitionCandidates.get(index);
            AcquisitionService.Response acquisitionResult = acquisition.calculateForOpportunity(
                    candidate.direct, acquisitionSummaries, inventoryInterval, acquisitionContext);
            candidate.acquisition = new AcquisitionDetails(
                    acquisitionResult.verified(),
                    acquisitionResult.conditional(),
                    acquisitionResult.items(),
                    acquisitionResult.references(),
                    acquisitionResult.limitations(),
                    acquisitionResult.warnings(),
                    acquisitionResult.selectionPolicy());
            candidate.acquisitionEvaluationStatus = "EVALUATED";
            candidate.canUseOwnedMaterials |= usesReferencedOwnedMaterial(acquisitionResult);
            candidate.ownedMaterialStatus = candidate.canUseOwnedMaterials
                    ? "MATCH"
                    : hasUnknownInventory(candidate, acquisitionResult) ? "UNKNOWN" : "NO_MATCH";
            warnings.addAll(acquisitionResult.warnings());
            limitations.addAll(acquisitionResult.limitations());
        }
        boolean acquisitionEvaluationComplete = craftCandidates.size() <= MAX_ACQUISITION_EVALUATIONS;
        boolean ownedMaterialSearchComplete = acquisitionEvaluationComplete && !candidateLimitReached
                && craftCandidates.stream().allMatch(candidate ->
                        "MATCH".equals(candidate.ownedMaterialStatus)
                                || "NO_MATCH".equals(candidate.ownedMaterialStatus));
        if (candidateLimitReached) limitations.add("CRAFTING_CANDIDATE_LIMIT_REACHED");
        if (!acquisitionEvaluationComplete) limitations.add("ACQUISITION_EVALUATION_LIMIT_REACHED");
        if (ownedMaterialsOnly && !ownedMaterialSearchComplete) {
            limitations.add("OWNED_MATERIAL_SEARCH_INCOMPLETE");
        }

        List<CraftCandidate> filteredCraft = craftCandidates.stream()
                .filter(candidate -> selectedProfession == null
                        || selectedProfession.equals(candidate.profession))
                .filter(candidate -> !ownedMaterialsOnly || candidate.canUseOwnedMaterials)
                .toList();
        List<CraftCandidate> returnedCraft = filteredCraft.stream().limit(resultLimit).toList();
        List<HistoricalProfitabilityService.RecipeInput> historicalInputs = returnedCraft.stream()
                .map(OpportunityService::historicalInput)
                .toList();
        Map<String, HistoricalProfitabilityService.Estimate> historicalEstimates =
                historicalProfitability.calculate(
                        historicalInputs, scenario, context.marketScope(), context.calculatedAt());
        returnedCraft.forEach(candidate -> {
            candidate.historicalProfitability = historicalEstimates.get(candidate.recipeId);
            if (candidate.historicalProfitability == null) {
                throw new IllegalStateException("Historical profitability was not returned for a recipe.");
            }
        });
        List<CraftingOpportunity> crafting = new ArrayList<>();
        for (int index = 0; index < returnedCraft.size(); index++) {
            CraftCandidate candidate = returnedCraft.get(index);
            ProcessingCalculator.Amount profit = candidate.direct.calculation() == null
                    ? null : candidate.direct.calculation().economicProfit();
            ProcessingCalculator.Amount cash = candidate.direct.calculation() == null
                    ? null : candidate.direct.calculation().inventoryCashRequired();
            String execution = "INELIGIBLE".equals(candidate.eligibility)
                    ? "INELIGIBLE" : "CONDITIONAL";
            crafting.add(new CraftingOpportunity(
                    index + 1,
                    candidate.recipeId,
                    candidate.profession,
                    candidate.name,
                    candidate.outputItemId,
                    candidate.eligibility,
                    candidate.eligibilityReasons,
                    "UNKNOWN",
                    execution,
                    profitabilityStatus(profit),
                    profit,
                    cash,
                    candidate.canUseOwnedMaterials,
                    candidate.ownedMaterialStatus,
                    candidate.acquisitionEvaluationStatus,
                    candidate.direct,
                    candidate.acquisition,
                    candidate.historicalProfitability));
        }

        List<GatheringCandidate> eligibleGatheringRows = gatheringRows.stream()
                .filter(row -> selectedProfession == null
                        || selectedProfession.equals(text(row.get("profession"))))
                .map(row -> new GatheringCandidate(
                        row, gatheringEligibility(row, characterId, skills)))
                .filter(candidate -> includeEligibility(
                        eligibilityFilter, candidate.eligibility(), false))
                .toList();
        List<GatheringCandidate> filteredGatheringRows = eligibleGatheringRows.stream()
                .limit(MAX_CANDIDATES)
                .toList();
        if (eligibleGatheringRows.size() > MAX_CANDIDATES) {
            candidateLimitReached = true;
            limitations.add("GATHERING_CANDIDATE_LIMIT_REACHED");
        }
        List<GatheringOpportunity> gatheringCandidates = new ArrayList<>();
        for (GatheringCandidate gatheringCandidate : filteredGatheringRows) {
            Map<String, Object> row = gatheringCandidate.reference();
            Long itemId = positiveLong(row.get("subjectKey"));
            if (itemId == null) {
                limitations.add("GATHERING_ITEM_ID_UNKNOWN");
                continue;
            }
            ProfitabilityService.MarketPrice price = profitability.marketPrice(
                    itemId, scenario, context.calculatedAt(), context);
            EligibilityResult eligibility = gatheringCandidate.eligibility();
            gatheringCandidates.add(new GatheringOpportunity(
                    0,
                    text(row.get("profession")),
                    Long.toString(itemId),
                    text(row.get("displayName")),
                    eligibility.status(),
                    eligibility.reasons(),
                    nonNegativeInteger(row.get("minimumSkill")),
                    skills.get(text(row.get("profession"))),
                    text(row.get("eligibilityStatus")),
                    price,
                    price.unitCopper() == null ? "INCOMPLETE" : "ESTIMATED",
                    null,
                    row));
            if (price.freshness() == EconomicPolicy.Freshness.STALE) warnings.add("MARKET_STALE");
            if (price.freshness() == EconomicPolicy.Freshness.UNKNOWN) {
                warnings.add("MARKET_OBSERVATION_TIME_UNKNOWN");
            }
        }
        gatheringCandidates.sort(gatheringComparator());
        List<GatheringOpportunity> gathering = new ArrayList<>();
        for (int index = 0; index < Math.min(resultLimit, gatheringCandidates.size()); index++) {
            GatheringOpportunity item = gatheringCandidates.get(index);
            gathering.add(new GatheringOpportunity(
                    index + 1, item.profession(), item.itemId(), item.name(), item.eligibility(),
                    item.eligibilityReasons(), item.minimumSkill(), item.characterSkill(),
                    item.referenceEligibility(), item.marketPrice(), item.marketValueStatus(),
                    null, item.reference()));
        }
        Set<Long> gatheringItemIds = gathering.stream()
                .map(item -> positiveLong(item.itemId()))
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Long> gatheringCurrentPrices = gathering.stream()
                .filter(item -> item.marketPrice().unitCopper() != null)
                .collect(java.util.stream.Collectors.toMap(
                        item -> positiveLong(item.itemId()),
                        item -> item.marketPrice().unitCopper()));
        Map<Long, HistoricalProfitabilityService.PriceEstimate> historicalGatheringPrices =
                historicalProfitability.calculatePrices(
                        gatheringItemIds,
                        gatheringCurrentPrices,
                        scenario,
                        context.marketScope(),
                        context.calculatedAt());
        gathering = gathering.stream().map(item -> new GatheringOpportunity(
                item.rank(),
                item.profession(),
                item.itemId(),
                item.name(),
                item.eligibility(),
                item.eligibilityReasons(),
                item.minimumSkill(),
                item.characterSkill(),
                item.referenceEligibility(),
                item.marketPrice(),
                item.marketValueStatus(),
                historicalGatheringPrices.get(positiveLong(item.itemId())),
                item.reference())).toList();
        boolean resultsTruncated = filteredCraft.size() > resultLimit
                || gatheringCandidates.size() > resultLimit
                || candidateLimitReached
                || (ownedMaterialsOnly && !ownedMaterialSearchComplete);
        return new Response(
                context.calculatedAt(),
                characterId,
                scenario,
                eligibilityFilter,
                context.marketScope(),
                context.mappingCoverage(),
                availableProfessions,
                candidateLimitReached,
                acquisitionEvaluationComplete,
                ownedMaterialSearchComplete,
                resultsTruncated,
                ownedMaterialsOnly,
                List.copyOf(crafting),
                List.copyOf(gathering),
                List.copyOf(limitations),
                List.copyOf(warnings));
    }

    private static HistoricalProfitabilityService.RecipeInput historicalInput(
            CraftCandidate candidate) {
        Map<String, Object> recipe = candidate.direct.recipe();
        Integer outputQuantity = recipe == null ? null : positiveInteger(recipe.get("outputQuantity"));
        List<HistoricalProfitabilityService.MaterialInput> materials =
                candidate.materialReferences.stream()
                        .map(material -> new HistoricalProfitabilityService.MaterialInput(
                                positiveLong(material.get("itemId")),
                                positiveInteger(material.get("quantity"))))
                        .toList();
        Long currentOutputPrice = candidate.outputItemId == null ? null
                : candidate.direct.outputs().stream()
                        .filter(output -> output.itemId() == candidate.outputItemId)
                        .map(output -> output.market().unitCopper())
                        .filter(price -> price != null)
                        .findFirst().orElse(null);
        return new HistoricalProfitabilityService.RecipeInput(
                candidate.recipeId,
                candidate.outputItemId,
                outputQuantity,
                materials,
                currentOutputPrice);
    }

    private boolean usesReferencedOwnedMaterial(AcquisitionService.Response acquisitionResult) {
        Set<Long> referencedIngredients = new HashSet<>();
        for (AcquisitionService.RecipeReference reference : acquisitionResult.references()) {
            for (Map<String, Object> material : reference.materials()) {
                Long itemId = positiveLong(material.get("itemId"));
                if (itemId != null) referencedIngredients.add(itemId);
            }
        }
        return acquisitionResult.items().stream().anyMatch(item ->
                referencedIngredients.contains(item.itemId())
                        && item.inventory().quantity() != null
                        && item.inventory().quantity() > 0);
    }

    private static boolean hasUnknownInventory(
            CraftCandidate candidate, AcquisitionService.Response acquisitionResult) {
        return candidate.direct.materials().stream()
                .anyMatch(material -> material.inventory().quantity() == null)
                || acquisitionResult.items().stream()
                        .anyMatch(item -> item.inventory().quantity() == null)
                || acquisitionResult.limitations().stream().anyMatch(reason ->
                        Set.of("PLANNING_DATA_LIMIT", "PLANNING_BRANCH_LIMIT",
                                "PLANNING_LIMIT_REACHED", "PLANNING_DEPTH_LIMIT",
                                "INTERMEDIATE_REFERENCE_INCOMPLETE")
                                .contains(reason));
    }

    private static EligibilityResult craftEligibility(
            EffectiveRecipeRead.Recipe recipe,
            String profession,
            UUID characterId,
            Map<String, Integer> skills) {
        Integer required = nonNegativeInteger(recipe.fields().get("learnedSkill"));
        Integer actual = skills.get(profession);
        if (characterId == null) {
            return new EligibilityResult("UNKNOWN", List.of("CHARACTER_NOT_SELECTED"), false);
        }
        if (actual == null) {
            return new EligibilityResult("UNKNOWN", List.of("CHARACTER_SKILL_UNKNOWN"), false);
        }
        if (required == null) {
            return new EligibilityResult("UNKNOWN", List.of("RECIPE_SKILL_REQUIREMENT_UNKNOWN"), false);
        }
        boolean verified = verifiedField(recipe.fields(), "learnedSkill");
        if (actual < required) {
            return new EligibilityResult(verified ? "INELIGIBLE" : "CONDITIONAL",
                    List.of(verified
                            ? "CHARACTER_SKILL_BELOW_RECIPE_REQUIREMENT"
                            : "RECIPE_SKILL_REQUIREMENT_UNVERIFIED"), false);
        }
        return verified
                ? new EligibilityResult("CONFIRMED", List.of(), true)
                : new EligibilityResult("CONDITIONAL",
                        List.of("RECIPE_SKILL_REQUIREMENT_UNVERIFIED"), false);
    }

    private static EligibilityResult gatheringEligibility(
            Map<String, Object> row, UUID characterId, Map<String, Integer> skills) {
        String profession = text(row.get("profession"));
        String status = text(row.get("eligibilityStatus"));
        boolean eligibilityVerified = verifiedField(row, "eligibilityStatus");
        Integer required = nonNegativeInteger(row.get("minimumSkill"));
        Integer actual = skills.get(profession);
        if (characterId == null) {
            return new EligibilityResult("UNKNOWN", List.of("CHARACTER_NOT_SELECTED"), false);
        }
        if (actual == null) {
            return new EligibilityResult("UNKNOWN", List.of("CHARACTER_SKILL_UNKNOWN"), false);
        }
        if (required == null) {
            return new EligibilityResult(
                    "UNKNOWN", List.of("GATHERING_SKILL_REQUIREMENT_UNKNOWN"), false);
        }
        if (!verifiedField(row, "minimumSkill")) {
            return new EligibilityResult("CONDITIONAL",
                    List.of("GATHERING_SKILL_REQUIREMENT_UNVERIFIED"), false);
        }
        if (actual < required) {
            return new EligibilityResult("INELIGIBLE",
                    List.of("CHARACTER_SKILL_BELOW_GATHERING_REQUIREMENT"), false);
        }
        if ("INELIGIBLE".equals(status) && eligibilityVerified) {
            return new EligibilityResult("INELIGIBLE",
                    List.of("REFERENCE_MARKS_INELIGIBLE"), false);
        }
        if (!"ELIGIBLE".equals(status) || !eligibilityVerified) {
            return new EligibilityResult("CONDITIONAL",
                    List.of("GATHERING_ELIGIBILITY_UNCONFIRMED"), true);
        }
        return new EligibilityResult("CONFIRMED", List.of(), true);
    }

    private static boolean includeEligibility(
            EligibilityFilter filter, EligibilityResult eligibility, boolean recipeKnowledgeUnknown) {
        return switch (filter) {
            case AVAILABLE -> eligibility.skillRequirementsMet();
            case POTENTIAL -> !"CONFIRMED".equals(eligibility.status()) || recipeKnowledgeUnknown;
            case ALL -> true;
        };
    }

    private static boolean verifiedField(Map<String, Object> subject, String fieldName) {
        Object rawFields = subject.get(subject.containsKey("effectiveFields")
                ? "effectiveFields" : "fields");
        if (!(rawFields instanceof Map<?, ?> fields)) return false;
        Object rawValue = fields.get(fieldName);
        if (rawValue instanceof ReferenceEffectiveRead.FieldValue value) {
            return "FOREVER_VERIFIED".equalsIgnoreCase(value.verificationStatus())
                    || "USER_CONFIRMED".equalsIgnoreCase(value.verificationStatus());
        }
        return false;
    }

    private static Comparator<CraftCandidate> craftComparator() {
        return Comparator
                .comparing((CraftCandidate candidate) -> candidate.direct.calculation() == null
                                || candidate.direct.calculation().economicProfit().value() == null)
                        .thenComparing(candidate -> candidate.direct.calculation() == null
                                        || candidate.direct.calculation().economicProfit().value() == null
                                ? BigInteger.ZERO
                                : new BigInteger(candidate.direct.calculation()
                                        .economicProfit().value()),
                                Comparator.reverseOrder())
                        .thenComparing(candidate -> candidate.profession)
                        .thenComparing(candidate -> candidate.recipeId);
    }

    private static Comparator<GatheringOpportunity> gatheringComparator() {
        return Comparator
                .comparing((GatheringOpportunity candidate) -> candidate.marketPrice().unitCopper() == null)
                .thenComparing(candidate -> candidate.marketPrice().unitCopper() == null
                                ? 0L : candidate.marketPrice().unitCopper(),
                        Comparator.reverseOrder())
                .thenComparing(GatheringOpportunity::profession)
                .thenComparing(GatheringOpportunity::itemId);
    }

    private static String profitabilityStatus(ProcessingCalculator.Amount profit) {
        if (profit == null || profit.value() == null) return "INCOMPLETE";
        return new BigInteger(profit.value()).signum() > 0 ? "PROFITABLE" : "UNPROFITABLE";
    }

    private static Long positiveLong(Object value) {
        if (!(value instanceof Number number)) {
            try {
                long parsed = Long.parseLong(String.valueOf(value));
                return parsed > 0 ? parsed : null;
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        long result = number.longValue();
        return result > 0 ? result : null;
    }

    private static Integer nonNegativeInteger(Object value) {
        if (!(value instanceof Number number)) return null;
        long result = number.longValue();
        return result >= 0 && result <= Integer.MAX_VALUE ? (int) result : null;
    }

    private static Integer positiveInteger(Object value) {
        if (!(value instanceof Number number)) return null;
        long result = number.longValue();
        return result > 0 && result <= Integer.MAX_VALUE ? (int) result : null;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
