package com.wowcompanion.profitability.application;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.wowcompanion.market.application.HistoricalMarketObservation;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.profitability.domain.EconomicPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HistoricalProfitabilityServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-06T12:34:56Z");
    private static final Instant END = NOW.truncatedTo(ChronoUnit.HOURS);
    private static final MarketScope MARKET = new MarketScope("US", "Normal", "Alliance");
    private static final long ORE = 101;
    private static final long BAR = 102;
    private static final long PRODUCT = 103;

    private final MarketSnapshotRead market = mock(MarketSnapshotRead.class);
    private final HistoricalProfitabilityService service =
            new HistoricalProfitabilityService(market);

    @Test
    void calculatesAlignedDirectMarginsAndCoverageWithoutInterpolatingGaps() {
        List<HistoricalMarketObservation> observations = observations(361, 5);
        when(market.historyForAnalytics(anySet(), eq(MARKET), eq(END.minus(720, ChronoUnit.HOURS)),
                eq(END))).thenReturn(observations);

        var estimate = service.calculate(
                List.of(recipe()), EconomicPolicy.PricingScenario.LOWEST_ASK, MARKET, NOW)
                .get("smelt-test-bar");

        assertEquals("UTC_HOUR_NEAREST_RANK", estimate.quantileMethod());
        assertEquals(167, estimate.sevenDay().validObservationCount());
        assertEquals(168, estimate.sevenDay().expectedObservationCount());
        assertTrue(estimate.sevenDay().sufficientCoverage());
        assertEquals("99.40", estimate.sevenDay().coveragePercent().toPlainString());
        assertEquals("45", estimate.sevenDay().medianProfitPerCraft().value());
        assertEquals("45", estimate.sevenDay().percentile25ProfitPerCraft().value());
        assertEquals("45", estimate.sevenDay().percentile75ProfitPerCraft().value());
        assertEquals("100.00", estimate.sevenDay().positiveProfitPeriodPercent().toPlainString());
        assertEquals(END.minus(168, ChronoUnit.HOURS),
                estimate.sevenDay().firstMatchedHour());
        assertEquals(END.minus(1, ChronoUnit.HOURS),
                estimate.sevenDay().lastMatchedHour());

        assertEquals(360, estimate.thirtyDay().validObservationCount());
        assertEquals("50.00", estimate.thirtyDay().coveragePercent().toPlainString());
        assertTrue(estimate.thirtyDay().sufficientCoverage());
        assertEquals("100", estimate.thirtyDay().medianHistoricalOutputPriceCopper().value());
        assertEquals("120", estimate.thirtyDay().currentOutputPriceCopper().value());
        assertEquals("20.00", estimate.thirtyDay()
                .currentPriceVsHistoricalPercent().toPlainString());
        verify(market).historyForAnalytics(anySet(), eq(MARKET),
                eq(END.minus(720, ChronoUnit.HOURS)), eq(END));
    }

    @Test
    void usesSelectedHistoricalPriceScenarioAndKeepsMissingValuesUnknown() {
        List<HistoricalMarketObservation> observations = observations(2, -1).stream()
                .map(item -> item.canonicalItemId() == BAR
                        ? new HistoricalMarketObservation(item.canonicalItemId(), item.observedAt(),
                                item.minimumCopper(), null)
                        : item)
                .toList();
        when(market.historyForAnalytics(anySet(), any(), any(), any())).thenReturn(observations);

        var estimate = service.calculate(
                List.of(recipe()), EconomicPolicy.PricingScenario.QUANTITY_WEIGHTED_MEDIAN,
                MARKET, NOW).get("smelt-test-bar");

        assertEquals(0, estimate.sevenDay().validObservationCount());
        assertFalse(estimate.sevenDay().sufficientCoverage());
        assertNull(estimate.sevenDay().medianProfitPerCraft().value());
        assertNull(estimate.sevenDay().positiveProfitPeriodPercent());
        assertEquals(List.of("HISTORY_COVERAGE_INCOMPLETE", "INSUFFICIENT_HISTORICAL_COVERAGE"),
                estimate.sevenDay().limitations().stream()
                        .filter(code -> code.equals("HISTORY_COVERAGE_INCOMPLETE")
                                || code.equals("INSUFFICIENT_HISTORICAL_COVERAGE"))
                        .toList());
    }

    @Test
    void reportsMissingHistoryInsteadOfZeroProfit() {
        when(market.historyForAnalytics(anySet(), any(), any(), any())).thenReturn(List.of());
        var estimate = service.calculate(
                List.of(recipe()), EconomicPolicy.PricingScenario.LOWEST_ASK, MARKET, NOW)
                .get("smelt-test-bar");

        assertEquals(0, estimate.thirtyDay().validObservationCount());
        assertEquals("0.00", estimate.thirtyDay().coveragePercent().toPlainString());
        assertNull(estimate.thirtyDay().medianProfitPerCraft().value());
        assertNull(estimate.thirtyDay().currentPriceVsHistoricalPercent());
        assertFalse(estimate.thirtyDay().sufficientCoverage());
    }

    @Test
    void summarizesGatheringPricesUsingLatestObservationPerHourAndSelectedScenario() {
        Instant firstHour = END.minus(2, ChronoUnit.HOURS);
        Instant lastHour = END.minus(1, ChronoUnit.HOURS);
        when(market.historyForAnalytics(anySet(), eq(MARKET),
                eq(END.minus(720, ChronoUnit.HOURS)), eq(END))).thenReturn(List.of(
                observation(ORE, firstHour.plus(5, ChronoUnit.MINUTES), 20L, 30L),
                observation(ORE, firstHour.plus(50, ChronoUnit.MINUTES), 40L, null),
                observation(ORE, lastHour.plus(10, ChronoUnit.MINUTES), 60L, 80L)));

        var estimate = service.calculatePrices(
                Set.of(ORE), Map.of(ORE, 60L), EconomicPolicy.PricingScenario.LOWEST_ASK,
                MARKET, NOW).get(ORE);

        assertEquals("40", estimate.sevenDay().medianHistoricalPriceCopper().value());
        assertEquals(2, estimate.sevenDay().validObservationCount());
        assertEquals("50.00", estimate.sevenDay()
                .currentPriceVsHistoricalPercent().toPlainString());
        assertEquals(firstHour, estimate.sevenDay().firstObservedHour());
        assertEquals(lastHour, estimate.sevenDay().lastObservedHour());
        assertFalse(estimate.sevenDay().sufficientCoverage());

        var weighted = service.calculatePrices(
                Set.of(ORE), Map.of(ORE, 60L),
                EconomicPolicy.PricingScenario.QUANTITY_WEIGHTED_MEDIAN, MARKET, NOW).get(ORE);
        assertEquals("80", weighted.sevenDay().medianHistoricalPriceCopper().value());
        assertEquals(1, weighted.sevenDay().validObservationCount());
        assertEquals(1, weighted.thirtyDay().validObservationCount());
        assertEquals("80", weighted.thirtyDay().medianHistoricalPriceCopper().value());
        assertEquals("-25.00", weighted.thirtyDay()
                .currentPriceVsHistoricalPercent().toPlainString());
    }

    private static HistoricalProfitabilityService.RecipeInput recipe() {
        return new HistoricalProfitabilityService.RecipeInput(
                "smelt-test-bar",
                PRODUCT,
                1,
                List.of(
                        new HistoricalProfitabilityService.MaterialInput(ORE, 1),
                        new HistoricalProfitabilityService.MaterialInput(BAR, 2)),
                120L);
    }

    private static List<HistoricalMarketObservation> observations(int hours, int missingBarHour) {
        List<HistoricalMarketObservation> result = new ArrayList<>();
        for (int offset = 1; offset <= hours; offset++) {
            Instant hour = END.minus(offset, ChronoUnit.HOURS);
            result.add(observation(ORE, hour.plus(1, ChronoUnit.MINUTES), 10L, 15L));
            if (offset != missingBarHour) {
                result.add(observation(BAR, hour.plus(2, ChronoUnit.MINUTES), 20L, 25L));
            }
            result.add(observation(PRODUCT, hour.plus(3, ChronoUnit.MINUTES), 100L, 110L));
        }
        return List.copyOf(result);
    }

    private static HistoricalMarketObservation observation(
            long itemId, Instant observedAt, Long minimum, Long weightedMedian) {
        return new HistoricalMarketObservation(itemId, observedAt, minimum, weightedMedian);
    }
}
