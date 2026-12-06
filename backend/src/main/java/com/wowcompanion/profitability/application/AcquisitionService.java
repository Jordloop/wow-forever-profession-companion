package com.wowcompanion.profitability.application;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.character.application.CharacterProfessionRead;
import com.wowcompanion.profitability.domain.AcquisitionPlanner;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.profitability.domain.ProcessingCalculator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AcquisitionService {
    private static final int MAX_RECIPES_PER_ITEM = 12;
    private static final int MAX_ITEM_CONTEXTS = 256;
    public record ItemContext(long itemId, String name, ProfitabilityService.MarketPrice market,
                              ProfitabilityService.Inventory inventory) {}
    public record RecipeReference(String recipeId, Map<String, Object> recipe,
                                  List<Map<String, Object>> materials) {}
    public record PlanView(AcquisitionPlanner.Plan plan, ProcessingCalculator.Amount economicProfit,
                           ProcessingCalculator.Amount cashSavings) {}
    public record Response(ProfitabilityService.Response direct, PlanView verified,
                           PlanView conditional, List<ItemContext> items,
                           List<RecipeReference> references,
                           List<String> limitations, List<String> warnings, String selectionPolicy) {}
    record OpportunityContext(ProfitabilityService.EvaluationContext economics,
                             Map<String, Integer> skills,
                             Map<String, List<Map<String, Object>>> recipeMaterials) {}

    private final ProfitabilityService profitability;
    private final EffectiveRecipeRead recipes;
    private final CharacterInventoryRead inventory;
    private final CharacterProfessionRead professions;

    public AcquisitionService(ProfitabilityService profitability, EffectiveRecipeRead recipes,
                              CharacterInventoryRead inventory, CharacterProfessionRead professions) {
        this.profitability = profitability;
        this.recipes = recipes;
        this.inventory = inventory;
        this.professions = professions;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Response calculate(String recipeId, long batches, String scenario, UUID characterId,
                              String inventoryInterval) {
        ProfitabilityService.Response direct = profitability.calculate(
                recipeId, batches, scenario, characterId, inventoryInterval);
        if (direct.calculation() == null) return unavailable(direct);
        List<Map<String, Object>> summaries = recipes.effectiveRecipeSummaries().stream()
                .sorted(Comparator.comparing(summary -> text(summary.get("id")),
                        Comparator.nullsLast(String::compareTo))).toList();
        return calculateForOpportunity(direct, summaries, inventoryInterval, null);
    }

    Response calculateForOpportunity(ProfitabilityService.Response direct,
                                     List<Map<String, Object>> summaries,
                                     String inventoryInterval,
                                     OpportunityContext opportunityContext) {
        if (direct.calculation() == null) return unavailable(direct);
        Map<Long, CharacterInventoryRead.Entry> holdings = opportunityContext == null
                ? direct.characterId() == null ? Map.of()
                        : inventory.inventoryForCharacter(direct.characterId())
                : opportunityContext.economics().holdings();
        Map<String, Integer> skills = opportunityContext == null
                ? direct.characterId() == null ? Map.of()
                        : professions.professionSkillsForCharacter(direct.characterId())
                : opportunityContext.skills();
        Instant now = direct.calculatedAt();
        Map<Long, String> names = new HashMap<>();
        for (var material : direct.materials()) names.put(material.itemId(), material.name());
        for (var output : direct.outputs()) names.put(output.itemId(), output.name());
        for (Map<String, Object> summary : summaries) {
            Long id = positiveLong(summary.get("outputItemId"));
            if (id != null && summary.get("outputItemName") != null) {
                names.putIfAbsent(id, summary.get("outputItemName").toString());
            }
        }
        Map<Long, ItemContext> contexts = new LinkedHashMap<>();
        Map<String, RecipeReference> references = new LinkedHashMap<>();
        Map<Long, List<AcquisitionPlanner.Recipe>> options = new HashMap<>();
        Set<String> limitations = new LinkedHashSet<>();
        AcquisitionPlanner planner = new AcquisitionPlanner(id -> {
            if (!contexts.containsKey(id) && contexts.size() >= MAX_ITEM_CONTEXTS) {
                limitations.add("PLANNING_DATA_LIMIT");
                return new AcquisitionPlanner.Item(names.get(id), null, null);
            }
            ItemContext context = contexts.computeIfAbsent(id, itemId -> {
                CharacterInventoryRead.Entry holding = holdings.get(itemId);
                var price = opportunityContext == null
                        ? profitability.price(itemId, direct.scenario(), now)
                        : profitability.marketPrice(
                                itemId, direct.scenario(), now, opportunityContext.economics());
                var itemInventory = new ProfitabilityService.Inventory(
                        holding == null ? null : holding.quantity(),
                        holding == null ? null : holding.updatedAt(),
                        EconomicPolicy.inventoryFreshness(
                                holding == null ? null : holding.updatedAt(), inventoryInterval, now));
                return new ItemContext(itemId, names.get(itemId), price, itemInventory);
            });
            return new AcquisitionPlanner.Item(context.name(), context.inventory().quantity(),
                    context.market().unitCopper());
        }, id -> options.computeIfAbsent(id, itemId -> {
            List<AcquisitionPlanner.Recipe> matches = new ArrayList<>();
            int candidates = 0;
            for (Map<String, Object> summary : summaries) {
                if (!Long.valueOf(itemId).equals(positiveLong(summary.get("outputItemId")))) continue;
                String profession = text(summary.get("profession"));
                if (profession == null || profession.isBlank()) continue;
                if (++candidates > MAX_RECIPES_PER_ITEM) {
                    limitations.add("PLANNING_BRANCH_LIMIT");
                    break;
                }
                String idValue = text(summary.get("id"));
                Integer output = positiveInteger(summary.get("outputQuantity"));
                if (idValue == null || output == null) {
                    limitations.add("INTERMEDIATE_REFERENCE_INCOMPLETE");
                    continue;
                }
                List<AcquisitionPlanner.Ingredient> ingredients = new ArrayList<>();
                List<Map<String, Object>> materials = opportunityContext == null
                        ? recipes.effectiveRecipeMaterials(idValue)
                        : opportunityContext.recipeMaterials().computeIfAbsent(
                                idValue, recipes::effectiveRecipeMaterials);
                boolean complete = !materials.isEmpty();
                for (Map<String, Object> material : materials) {
                    Long materialId = positiveLong(material.get("itemId"));
                    Integer quantity = positiveInteger(material.get("quantity"));
                    if (materialId == null || quantity == null) {
                        complete = false;
                        continue;
                    }
                    if (material.get("name") != null) {
                        names.putIfAbsent(materialId, material.get("name").toString());
                    }
                    ingredients.add(new AcquisitionPlanner.Ingredient(materialId, quantity));
                }
                if (!complete) {
                    limitations.add("INTERMEDIATE_REFERENCE_INCOMPLETE");
                    continue;
                }
                references.put(idValue, new RecipeReference(idValue, summary, List.copyOf(materials)));
                Integer requiredSkill = positiveInteger(summary.get("learnedSkill"));
                Integer actualSkill = skills.get(profession);
                if (requiredSkill != null && actualSkill != null && actualSkill < requiredSkill) {
                    limitations.add("CHARACTER_SKILL_BELOW_RECIPE_REQUIREMENT");
                    continue;
                }
                List<String> recipeLimitations = new ArrayList<>();
                recipeLimitations.add("RECIPE_KNOWLEDGE_UNKNOWN");
                if (requiredSkill == null) recipeLimitations.add("RECIPE_SKILL_REQUIREMENT_UNKNOWN");
                if (actualSkill == null) recipeLimitations.add("CHARACTER_SKILL_UNKNOWN");
                matches.add(new AcquisitionPlanner.Recipe(idValue, text(summary.get("name")),
                        itemId, output, List.copyOf(ingredients),
                        AcquisitionPlanner.Eligibility.CONDITIONAL, List.copyOf(recipeLimitations)));
            }
            return List.copyOf(matches);
        }));
        List<AcquisitionPlanner.Requirement> requirements = new ArrayList<>();
        for (var material : direct.calculation().materials()) {
            if (material.required().value() == null) {
                limitations.addAll(material.required().reasons());
            } else {
                requirements.add(new AcquisitionPlanner.Requirement(
                        material.itemId(), new BigInteger(material.required().value())));
            }
        }
        if (direct.calculation().totalMaterialMarketValue().reasons()
                .contains("MATERIAL_REFERENCE_INCOMPLETE")) {
            limitations.add("MATERIAL_REFERENCE_INCOMPLETE");
        }
        AcquisitionPlanner.Result result = limitations.isEmpty()
                ? planner.plan(requirements, direct.outputs().isEmpty() ? 0 : direct.outputs().getFirst().itemId())
                : new AcquisitionPlanner.Result(null, null, List.of());
        limitations.addAll(result.limitations());
        Set<String> warnings = new LinkedHashSet<>(direct.warnings());
        for (ItemContext context : contexts.values()) {
            if (context.market().freshness() == EconomicPolicy.Freshness.STALE) warnings.add("MARKET_STALE");
            if (context.market().freshness() == EconomicPolicy.Freshness.UNKNOWN) {
                warnings.add("MARKET_OBSERVATION_TIME_UNKNOWN");
            }
            if (context.inventory().quantity() != null
                    && context.inventory().freshness() == EconomicPolicy.Freshness.STALE) {
                warnings.add("INVENTORY_STALE");
            }
            if (context.inventory().quantity() != null
                    && context.inventory().freshness() == EconomicPolicy.Freshness.UNKNOWN) {
                warnings.add("INVENTORY_UPDATE_TIME_UNKNOWN");
            }
        }
        return new Response(direct, view(result.verified(), direct.calculation()),
                view(result.conditional(), direct.calculation()), List.copyOf(contexts.values()),
                List.copyOf(references.values()),
                List.copyOf(limitations), List.copyOf(warnings), "LOWEST_ECONOMIC_COST_THEN_CASH");
    }

    private static Response unavailable(ProfitabilityService.Response direct) {
        return new Response(direct, null, null, List.of(), List.of(), direct.reasons(),
                direct.warnings(), "LOWEST_ECONOMIC_COST_THEN_CASH");
    }

    private static PlanView view(AcquisitionPlanner.Plan plan, ProcessingCalculator.Result direct) {
        if (plan == null) return null;
        return new PlanView(plan, subtract(direct.netSaleProceeds(), plan.economicMaterialCost()),
                subtract(direct.inventoryCashRequired(), plan.cashRequired()));
    }

    private static ProcessingCalculator.Amount subtract(ProcessingCalculator.Amount left,
                                                         AcquisitionPlanner.Amount right) {
        if (left.value() == null || right.value() == null) {
            Set<String> reasons = new LinkedHashSet<>(left.reasons());
            reasons.addAll(right.reasons());
            return new ProcessingCalculator.Amount(null, List.copyOf(reasons));
        }
        return new ProcessingCalculator.Amount(
                new BigInteger(left.value()).subtract(new BigInteger(right.value())).toString(), List.of());
    }

    private static Long positiveLong(Object value) {
        if (!(value instanceof Number number) || number.longValue() <= 0) return null;
        return number.longValue();
    }

    private static Integer positiveInteger(Object value) {
        Long result = positiveLong(value);
        return result != null && result <= Integer.MAX_VALUE ? result.intValue() : null;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
