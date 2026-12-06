package com.wowcompanion.profitability.application;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.wowcompanion.catalog.application.EffectiveRecipeRead;
import com.wowcompanion.character.application.CharacterInventoryRead;
import com.wowcompanion.character.application.CharacterInventoryRead.Entry;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.profitability.domain.ProcessingCalculator;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProfitabilityService {
    public record MarketPrice(Long unitCopper, String availability, String provenance,
                              Instant observedAt, Instant retrievedAt, Instant publishedAt,
                              EconomicPolicy.Freshness freshness) {}
    public record Inventory(Integer quantity, Instant updatedAt, EconomicPolicy.Freshness freshness) {}
    public record MaterialContext(long itemId, String name, Object effectiveFields,
                                  MarketPrice market, Inventory inventory) {}
    public record OutputContext(long itemId, String name, MarketPrice market) {}
    public record Policy(int saleCutPercent, String feeRounding, String feeAggregation,
                         boolean depositLossesIncluded, int marketFreshnessHours,
                         String inventoryFreshnessInterval, String priceDisclaimer) {}
    public record Response(String recipeId, UUID characterId, long batches,
                           EconomicPolicy.PricingScenario scenario, Instant calculatedAt,
                           MarketScope marketScope, Map<String, Object> mappingCoverage,
                           Policy policy, String availability, List<String> reasons,
                           List<String> warnings,
                           Map<String, Object> recipe, List<MaterialContext> materials,
                           List<OutputContext> outputs, ProcessingCalculator.Result calculation) {}

    record EvaluationContext(Instant calculatedAt, MarketScope marketScope,
                             Map<String, Object> mappingCoverage,
                             Map<Long, Entry> holdings, Map<Long, MarketPrice> prices) {}

    private final EffectiveRecipeRead recipes;
    private final CharacterInventoryRead inventory;
    private final MarketSnapshotRead market;
    private final Clock clock;
    private final ProcessingCalculator calculator = new ProcessingCalculator();

    public ProfitabilityService(EffectiveRecipeRead recipes, CharacterInventoryRead inventory,
                                MarketSnapshotRead market, Clock clock) {
        this.recipes = recipes;
        this.inventory = inventory;
        this.market = market;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Response calculate(String recipeId, long batches, String scenarioValue,
                              UUID characterId, String inventoryInterval) {
        if (recipeId == null || recipeId.isBlank() || batches < 1) {
            throw new InvalidRequestException("PROFITABILITY_REQUEST_INVALID",
                    "A recipe and positive craft batch count are required.");
        }
        EconomicPolicy.PricingScenario scenario = EconomicPolicy.scenario(scenarioValue);
        EconomicPolicy.validateInventoryInterval(inventoryInterval);
        EvaluationContext context = evaluationContext(characterId);
        EffectiveRecipeRead.Recipe selected = recipes.effectiveRecipe(recipeId).orElse(null);
        return calculate(recipeId, batches, scenario, characterId, inventoryInterval, selected, context);
    }

    EvaluationContext evaluationContext(UUID characterId) {
        return new EvaluationContext(clock.instant(), market.marketScope(), market.currentCoverage(),
                characterId == null ? Map.of() : inventory.inventoryForCharacter(characterId),
                new HashMap<>());
    }

    Response calculate(String recipeId, long batches, EconomicPolicy.PricingScenario scenario,
                       UUID characterId, String inventoryInterval,
                       EffectiveRecipeRead.Recipe selected, EvaluationContext context) {
        if (recipeId == null || recipeId.isBlank() || batches < 1) {
            throw new InvalidRequestException("PROFITABILITY_REQUEST_INVALID",
                    "A recipe and positive craft batch count are required.");
        }
        EconomicPolicy.validateInventoryInterval(inventoryInterval);
        Instant now = context.calculatedAt();
        Policy policy = new Policy(EconomicPolicy.SALE_CUT_PERCENT, "FLOOR_WHOLE_COPPER",
                "PER_OUTPUT_ITEM_FOR_ALL_BATCHES", false, 2, inventoryInterval,
                "Snapshot asking prices are indicative, not guaranteed purchase or sale prices.");
        if (selected == null) {
            return new Response(recipeId, characterId, batches, scenario, now, context.marketScope(),
                    context.mappingCoverage(), policy, "UNAVAILABLE",
                    List.of("RECIPE_OR_ACTIVITY_UNSUPPORTED"),
                    List.of(), null, List.of(), List.of(), null);
        }
        Map<String, Object> recipe = selected.fields();
        Map<Long, MarketPrice> prices = new HashMap<>();
        List<ProcessingCalculator.Material> materialInputs = new ArrayList<>();
        List<MaterialContext> materialContexts = new ArrayList<>();
        boolean materialReferenceComplete = !selected.materials().isEmpty();
        for (Map<String, Object> material : selected.materials()) {
            Long itemId = positiveLong(material.get("itemId"));
            if (itemId == null) {
                materialReferenceComplete = false;
                continue;
            }
            MarketPrice price = marketPrice(itemId, scenario, now, context);
            prices.put(itemId, price);
            Entry holding = context.holdings().get(itemId);
            Inventory itemInventory = new Inventory(holding == null ? null : holding.quantity(),
                    holding == null ? null : holding.updatedAt(),
                    EconomicPolicy.inventoryFreshness(
                            holding == null ? null : holding.updatedAt(), inventoryInterval, now));
            materialInputs.add(new ProcessingCalculator.Material(itemId,
                    positiveInteger(material.get("quantity")), itemInventory.quantity(), price.unitCopper()));
            materialContexts.add(new MaterialContext(itemId, text(material.get("name")),
                    material.get("effectiveFields"), price, itemInventory));
        }
        List<ProcessingCalculator.Output> outputInputs = new ArrayList<>();
        List<OutputContext> outputContexts = new ArrayList<>();
        Long outputId = positiveLong(recipe.get("outputItemId"));
        if (outputId != null) {
            MarketPrice price = marketPrice(outputId, scenario, now, context);
            prices.put(outputId, price);
            outputInputs.add(new ProcessingCalculator.Output(outputId,
                    positiveInteger(recipe.get("outputQuantity")), price.unitCopper()));
            outputContexts.add(new OutputContext(outputId, text(recipe.get("outputItemName")), price));
        }
        ProcessingCalculator.Result result = calculator.calculate(
                batches, materialInputs, outputInputs, materialReferenceComplete);
        Set<String> warnings = new LinkedHashSet<>();
        if (context.mappingCoverage() != null
                && Boolean.FALSE.equals(context.mappingCoverage().get("mappingComplete"))) {
            warnings.add("MARKET_MAPPING_INCOMPLETE");
        }
        if (prices.values().stream().anyMatch(price -> price.freshness() == EconomicPolicy.Freshness.STALE)) {
            warnings.add("MARKET_STALE");
        }
        if (prices.values().stream().anyMatch(price -> price.freshness() == EconomicPolicy.Freshness.UNKNOWN)) {
            warnings.add("MARKET_OBSERVATION_TIME_UNKNOWN");
        }
        for (MaterialContext material : materialContexts) {
            if (material.inventory().quantity() == null) continue;
            if (material.inventory().freshness() == EconomicPolicy.Freshness.STALE) {
                warnings.add("INVENTORY_STALE");
            } else if (material.inventory().freshness() == EconomicPolicy.Freshness.UNKNOWN) {
                warnings.add("INVENTORY_UPDATE_TIME_UNKNOWN");
            }
        }
        return new Response(recipeId, characterId, batches, scenario, now, context.marketScope(),
                context.mappingCoverage(), policy, "CALCULATED", List.of(), List.copyOf(warnings),
                recipe, List.copyOf(materialContexts),
                List.copyOf(outputContexts), result);
    }

    MarketPrice price(long itemId, EconomicPolicy.PricingScenario scenario, Instant now) {
        Optional<Map<String, Object>> snapshot = market.publishedSnapshot(itemId);
        if (snapshot.isEmpty()) {
            return new MarketPrice(null, "SNAPSHOT_UNAVAILABLE_OR_UNMAPPED", null, null, null, null,
                    EconomicPolicy.Freshness.UNKNOWN);
        }
        Map<String, Object> row = snapshot.get();
        Object rawPrice = row.get(scenario == EconomicPolicy.PricingScenario.LOWEST_ASK
                ? "minimumCopper" : "quantityWeightedMedianCopper");
        Long price = rawPrice instanceof Number number ? number.longValue() : null;
        if (price != null && price < 0) {
            throw new IllegalStateException("Published market price is negative.");
        }
        Instant observedAt = instant(row.get("observedAt"));
        return new MarketPrice(price, price == null ? "PRICE_UNKNOWN" : "AVAILABLE",
                text(row.get("provenance")), observedAt, instant(row.get("retrievedAt")),
                instant(row.get("publishedAt")), EconomicPolicy.marketFreshness(observedAt, now));
    }

    MarketPrice marketPrice(long itemId, EconomicPolicy.PricingScenario scenario,
                            Instant now, EvaluationContext context) {
        return context.prices().computeIfAbsent(itemId, id -> price(id, scenario, now));
    }

    private static Integer positiveInteger(Object value) {
        if (!(value instanceof Number number)) return null;
        long result = number.longValue();
        return result > 0 && result <= Integer.MAX_VALUE ? (int) result : null;
    }

    private static Long positiveLong(Object value) {
        if (!(value instanceof Number number)) return null;
        long result = number.longValue();
        return result > 0 ? result : null;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offset) return offset.toInstant();
        if (value instanceof java.util.Date date) return date.toInstant();
        throw new IllegalStateException("Unexpected market timestamp type.");
    }
}
