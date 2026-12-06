package com.wowcompanion.profitability.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.wowcompanion.market.application.HistoricalMarketObservation;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import com.wowcompanion.profitability.domain.ProcessingCalculator;
import org.springframework.stereotype.Service;

@Service
public class HistoricalProfitabilityService {
    private static final int SEVEN_DAY_HOURS = 168;
    private static final int THIRTY_DAY_HOURS = 720;
    private static final String QUANTILE_METHOD = "UTC_HOUR_NEAREST_RANK";

    public record MaterialInput(Long canonicalItemId, Integer quantityPerCraft) {}

    public record RecipeInput(
            String recipeId,
            Long outputCanonicalItemId,
            Integer outputQuantityPerCraft,
            List<MaterialInput> materials,
            Long currentOutputPriceCopper) {
        public RecipeInput {
            materials = List.copyOf(materials);
        }
    }

    public record Period(
            ProcessingCalculator.Amount medianProfitPerCraft,
            ProcessingCalculator.Amount percentile25ProfitPerCraft,
            ProcessingCalculator.Amount percentile75ProfitPerCraft,
            ProcessingCalculator.Amount currentOutputPriceCopper,
            ProcessingCalculator.Amount medianHistoricalOutputPriceCopper,
            BigDecimal currentPriceVsHistoricalPercent,
            BigDecimal positiveProfitPeriodPercent,
            int validObservationCount,
            int expectedObservationCount,
            BigDecimal coveragePercent,
            Instant firstMatchedHour,
            Instant lastMatchedHour,
            boolean sufficientCoverage,
            List<String> limitations) {
        public Period {
            limitations = List.copyOf(limitations);
        }
    }

    public record Estimate(String quantileMethod, Period sevenDay, Period thirtyDay) {}

    public record PricePeriod(
            ProcessingCalculator.Amount medianHistoricalPriceCopper,
            ProcessingCalculator.Amount currentPriceCopper,
            BigDecimal currentPriceVsHistoricalPercent,
            int validObservationCount,
            int expectedObservationCount,
            BigDecimal coveragePercent,
            Instant firstObservedHour,
            Instant lastObservedHour,
            boolean sufficientCoverage,
            List<String> limitations) {
        public PricePeriod {
            limitations = List.copyOf(limitations);
        }
    }

    public record PriceEstimate(PricePeriod sevenDay, PricePeriod thirtyDay) {}

    private record Sample(Instant hour, java.math.BigInteger profit, long outputPrice) {}

    private final MarketSnapshotRead market;
    private final ProcessingCalculator calculator = new ProcessingCalculator();

    public HistoricalProfitabilityService(MarketSnapshotRead market) {
        this.market = market;
    }

    public Map<String, Estimate> calculate(
            List<RecipeInput> recipes,
            EconomicPolicy.PricingScenario scenario,
            MarketScope marketScope,
            Instant calculatedAt) {
        Instant until = calculatedAt.truncatedTo(ChronoUnit.HOURS);
        Instant from = until.minus(THIRTY_DAY_HOURS, ChronoUnit.HOURS);
        Set<Long> itemIds = new LinkedHashSet<>();
        recipes.forEach(recipe -> {
            if (recipe.outputCanonicalItemId() != null && recipe.outputCanonicalItemId() > 0) {
                itemIds.add(recipe.outputCanonicalItemId());
            }
            recipe.materials().stream()
                    .map(MaterialInput::canonicalItemId)
                    .filter(id -> id != null && id > 0)
                    .forEach(itemIds::add);
        });
        List<HistoricalMarketObservation> observations = itemIds.isEmpty()
                ? List.of() : market.historyForAnalytics(itemIds, marketScope, from, until);
        Map<Long, Map<Instant, HistoricalMarketObservation>> byItemAndHour =
                observationsByItemAndHour(observations);
        Map<String, Estimate> result = new LinkedHashMap<>();
        for (RecipeInput recipe : recipes) {
            result.put(recipe.recipeId(), new Estimate(
                    QUANTILE_METHOD,
                    calculatePeriod(recipe, byItemAndHour, scenario,
                            until.minus(SEVEN_DAY_HOURS, ChronoUnit.HOURS), until, SEVEN_DAY_HOURS),
                    calculatePeriod(recipe, byItemAndHour, scenario, from, until, THIRTY_DAY_HOURS)));
        }
        return Map.copyOf(result);
    }

    public Map<Long, PriceEstimate> calculatePrices(
            Set<Long> canonicalItemIds,
            Map<Long, Long> currentPrices,
            EconomicPolicy.PricingScenario scenario,
            MarketScope marketScope,
            Instant calculatedAt) {
        if (canonicalItemIds.isEmpty()) {
            return Map.of();
        }
        Instant until = calculatedAt.truncatedTo(ChronoUnit.HOURS);
        Instant from = until.minus(THIRTY_DAY_HOURS, ChronoUnit.HOURS);
        Map<Long, Map<Instant, HistoricalMarketObservation>> history =
                observationsByItemAndHour(market.historyForAnalytics(
                        canonicalItemIds, marketScope, from, until));
        Map<Long, PriceEstimate> result = new LinkedHashMap<>();
        canonicalItemIds.stream().sorted().forEach(itemId -> {
            Long currentPrice = currentPrices.get(itemId);
            result.put(itemId, new PriceEstimate(
                    calculatePricePeriod(itemId, currentPrice, history, scenario,
                            until.minus(SEVEN_DAY_HOURS, ChronoUnit.HOURS), until, SEVEN_DAY_HOURS),
                    calculatePricePeriod(itemId, currentPrice, history, scenario,
                            from, until, THIRTY_DAY_HOURS)));
        });
        return Map.copyOf(result);
    }

    private PricePeriod calculatePricePeriod(
            long itemId,
            Long currentPrice,
            Map<Long, Map<Instant, HistoricalMarketObservation>> history,
            EconomicPolicy.PricingScenario scenario,
            Instant from,
            Instant until,
            int expectedHours) {
        List<String> limitations = new ArrayList<>();
        List<Long> prices = new ArrayList<>();
        List<Instant> hours = new ArrayList<>();
        for (Instant hour = from; hour.isBefore(until); hour = hour.plus(1, ChronoUnit.HOURS)) {
            Long price = selectedPrice(observation(history, itemId, hour), scenario);
            if (price != null && price >= 0) {
                prices.add(price);
                hours.add(hour);
            }
        }
        Long median = nearestRankLong(prices, 1, 2);
        if (prices.size() < expectedHours) limitations.add("HISTORY_COVERAGE_INCOMPLETE");
        boolean sufficientCoverage = prices.size() >= expectedHours / 2;
        if (!sufficientCoverage) limitations.add("INSUFFICIENT_HISTORICAL_COVERAGE");
        if (currentPrice == null) limitations.add("CURRENT_MARKET_PRICE_UNKNOWN");
        if (median != null && median == 0L) limitations.add("HISTORICAL_PRICE_ZERO");
        return new PricePeriod(
                amount(median, "HISTORICAL_OBSERVATIONS_UNAVAILABLE"),
                amount(currentPrice, "CURRENT_MARKET_PRICE_UNKNOWN"),
                priceDelta(currentPrice, median),
                prices.size(),
                expectedHours,
                percentage(prices.size(), expectedHours),
                hours.isEmpty() ? null : hours.getFirst(),
                hours.isEmpty() ? null : hours.getLast(),
                sufficientCoverage,
                limitations);
    }

    private static Map<Long, Map<Instant, HistoricalMarketObservation>> observationsByItemAndHour(
            List<HistoricalMarketObservation> observations) {
        Map<Long, Map<Instant, HistoricalMarketObservation>> byItemAndHour = new HashMap<>();
        for (HistoricalMarketObservation observation : observations) {
            Instant hour = observation.observedAt().truncatedTo(ChronoUnit.HOURS);
            byItemAndHour.computeIfAbsent(observation.canonicalItemId(), ignored -> new HashMap<>())
                    .merge(hour, observation, (existing, incoming) ->
                            existing.observedAt().isAfter(incoming.observedAt()) ? existing : incoming);
        }
        return byItemAndHour;
    }

    private Period calculatePeriod(
            RecipeInput recipe,
            Map<Long, Map<Instant, HistoricalMarketObservation>> history,
            EconomicPolicy.PricingScenario scenario,
            Instant from,
            Instant until,
            int expectedHours) {
        List<String> limitations = new ArrayList<>();
        boolean referenceComplete = completeReference(recipe);
        if (!referenceComplete) limitations.add("RECIPE_REFERENCE_INCOMPLETE");
        if (recipe.currentOutputPriceCopper() == null) {
            limitations.add("CURRENT_OUTPUT_PRICE_UNKNOWN");
        }
        List<Sample> samples = new ArrayList<>();
        if (referenceComplete) {
            for (Instant hour = from; hour.isBefore(until); hour = hour.plus(1, ChronoUnit.HOURS)) {
                HistoricalMarketObservation outputObservation =
                        observation(history, recipe.outputCanonicalItemId(), hour);
                Long outputPrice = selectedPrice(outputObservation, scenario);
                if (outputPrice == null) continue;
                List<ProcessingCalculator.Material> materials = new ArrayList<>();
                boolean allPricesAvailable = true;
                for (MaterialInput material : recipe.materials()) {
                    Long price = selectedPrice(
                            observation(history, material.canonicalItemId(), hour), scenario);
                    if (price == null) {
                        allPricesAvailable = false;
                        break;
                    }
                    materials.add(new ProcessingCalculator.Material(
                            material.canonicalItemId(), material.quantityPerCraft(), null, price));
                }
                if (!allPricesAvailable) continue;
                ProcessingCalculator.Result calculation = calculator.calculate(
                        1, materials, List.of(new ProcessingCalculator.Output(
                                recipe.outputCanonicalItemId(),
                                recipe.outputQuantityPerCraft(),
                                outputPrice)), true);
                String profit = calculation.economicProfit().value();
                if (profit != null) {
                    samples.add(new Sample(hour, new java.math.BigInteger(profit), outputPrice));
                }
            }
        }
        if (samples.size() < expectedHours) limitations.add("HISTORY_COVERAGE_INCOMPLETE");
        boolean sufficientCoverage = samples.size() >= expectedHours / 2;
        if (!sufficientCoverage) limitations.add("INSUFFICIENT_HISTORICAL_COVERAGE");
        List<java.math.BigInteger> profits = samples.stream()
                .map(Sample::profit).sorted().toList();
        List<Long> outputPrices = samples.stream()
                .map(Sample::outputPrice).sorted().toList();
        Long medianOutput = nearestRankLong(outputPrices, 1, 2);
        BigDecimal priceDelta = priceDelta(recipe.currentOutputPriceCopper(), medianOutput);
        if (medianOutput != null && medianOutput == 0L) {
            limitations.add("HISTORICAL_OUTPUT_PRICE_ZERO");
        }
        int positiveCount = (int) profits.stream().filter(value -> value.signum() > 0).count();
        return new Period(
                amount(nearestRankInteger(profits, 1, 2), "HISTORICAL_OBSERVATIONS_UNAVAILABLE"),
                amount(nearestRankInteger(profits, 1, 4), "HISTORICAL_OBSERVATIONS_UNAVAILABLE"),
                amount(nearestRankInteger(profits, 3, 4), "HISTORICAL_OBSERVATIONS_UNAVAILABLE"),
                amount(recipe.currentOutputPriceCopper(), "CURRENT_OUTPUT_PRICE_UNKNOWN"),
                amount(medianOutput, "HISTORICAL_OBSERVATIONS_UNAVAILABLE"),
                priceDelta,
                profits.isEmpty() ? null : percentage(positiveCount, profits.size()),
                samples.size(),
                expectedHours,
                percentage(samples.size(), expectedHours),
                samples.isEmpty() ? null : samples.getFirst().hour(),
                samples.isEmpty() ? null : samples.getLast().hour(),
                sufficientCoverage,
                limitations);
    }

    private static boolean completeReference(RecipeInput recipe) {
        if (recipe.outputCanonicalItemId() == null || recipe.outputCanonicalItemId() <= 0
                || recipe.outputQuantityPerCraft() == null || recipe.outputQuantityPerCraft() <= 0
                || recipe.materials().isEmpty()) {
            return false;
        }
        Set<Long> itemIds = new LinkedHashSet<>();
        for (MaterialInput material : recipe.materials()) {
            if (material.canonicalItemId() == null || material.canonicalItemId() <= 0
                    || material.quantityPerCraft() == null || material.quantityPerCraft() <= 0
                    || !itemIds.add(material.canonicalItemId())) {
                return false;
            }
        }
        return true;
    }

    private static HistoricalMarketObservation observation(
            Map<Long, Map<Instant, HistoricalMarketObservation>> history, Long itemId, Instant hour) {
        return history.getOrDefault(itemId, Map.of()).get(hour);
    }

    private static Long selectedPrice(
            HistoricalMarketObservation observation, EconomicPolicy.PricingScenario scenario) {
        if (observation == null) return null;
        return scenario == EconomicPolicy.PricingScenario.LOWEST_ASK
                ? observation.minimumCopper()
                : observation.quantityWeightedMedianCopper();
    }

    private static Long nearestRankLong(List<Long> sorted, int numerator, int denominator) {
        if (sorted.isEmpty()) return null;
        int index = (int) (((long) sorted.size() * numerator + denominator - 1) / denominator) - 1;
        return sorted.get(Math.max(index, 0));
    }

    private static java.math.BigInteger nearestRankInteger(
            List<java.math.BigInteger> sorted, int numerator, int denominator) {
        if (sorted.isEmpty()) return null;
        int index = (int) (((long) sorted.size() * numerator + denominator - 1) / denominator) - 1;
        return sorted.get(Math.max(index, 0));
    }

    private static ProcessingCalculator.Amount amount(Long value, String reason) {
        return value == null
                ? new ProcessingCalculator.Amount(null, List.of(reason))
                : new ProcessingCalculator.Amount(value.toString(), List.of());
    }

    private static ProcessingCalculator.Amount amount(java.math.BigInteger value, String reason) {
        return value == null
                ? new ProcessingCalculator.Amount(null, List.of(reason))
                : new ProcessingCalculator.Amount(value.toString(), List.of());
    }

    private static BigDecimal percentage(int numerator, int denominator) {
        return BigDecimal.valueOf(numerator).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal priceDelta(Long current, Long historicalMedian) {
        if (current == null || historicalMedian == null || historicalMedian == 0) return null;
        return BigDecimal.valueOf(current).subtract(BigDecimal.valueOf(historicalMedian))
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(historicalMedian), 2, RoundingMode.HALF_UP);
    }
}
