package com.wowcompanion.profitability.domain;

import java.util.List;

import com.wowcompanion.shared.application.InvalidRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessingCalculatorTest {
    private final ProcessingCalculator calculator = new ProcessingCalculator();

    @Test
    void bronzeOwnershipChangesCashButNotEconomicProfit() {
        var outputs = List.of(new ProcessingCalculator.Output(3, 2, 190L));
        var both = calculator.calculate(1, List.of(
                new ProcessingCalculator.Material(1, 1, 1, 115L),
                new ProcessingCalculator.Material(2, 1, 1, 215L)), outputs);
        assertEquals("330", both.totalMaterialMarketValue().value());
        assertEquals("330", both.buyAllAcquisitionCost().value());
        assertEquals("0", both.inventoryCashRequired().value());
        assertEquals("330", both.ownedOpportunityCost().value());
        assertEquals("380", both.grossOutputValue().value());
        assertEquals("19", both.auctionFee().value());
        assertEquals("361", both.netSaleProceeds().value());
        assertEquals("31", both.economicProfit().value());

        var partial = calculator.calculate(1, List.of(
                new ProcessingCalculator.Material(1, 1, 1, 115L),
                new ProcessingCalculator.Material(2, 1, 0, 215L)), outputs);
        assertEquals("215", partial.inventoryCashRequired().value());
        assertEquals("115", partial.ownedOpportunityCost().value());
        assertEquals("31", partial.economicProfit().value());
        assertEquals("1", partial.materials().get(1).additionalNeeded().value());
    }

    @Test
    void scalesBatchesAndCalculatesBreakEvenAndLoss() {
        var result = calculator.calculate(3, List.of(
                new ProcessingCalculator.Material(1, 2, 2, 10L),
                new ProcessingCalculator.Material(2, 1, 0, 30L)),
                List.of(new ProcessingCalculator.Output(3, 2, 50L)));
        assertEquals("6", result.materials().get(0).required().value());
        assertEquals("4", result.materials().get(0).additionalNeeded().value());
        assertEquals("150", result.totalMaterialMarketValue().value());
        assertEquals("130", result.inventoryCashRequired().value());
        assertEquals("300", result.grossOutputValue().value());
        assertEquals("15", result.auctionFee().value());
        assertEquals("135", result.economicProfit().value());

        var zero = calculator.calculate(1, List.of(new ProcessingCalculator.Material(1, 1, 0, 19L)),
                List.of(new ProcessingCalculator.Output(2, 1, 20L)));
        assertEquals("0", zero.economicProfit().value());
        var loss = calculator.calculate(1, List.of(new ProcessingCalculator.Material(1, 1, 0, 20L)),
                List.of(new ProcessingCalculator.Output(2, 1, 20L)));
        assertEquals("-1", loss.economicProfit().value());
    }

    @Test
    void feesFloorPerOutputAcrossTheWholeBatch() {
        var result = calculator.calculate(2, List.of(), List.of(
                new ProcessingCalculator.Output(1, 1, 19L),
                new ProcessingCalculator.Output(2, 1, 20L)));
        assertEquals("78", result.grossOutputValue().value());
        assertEquals("3", result.auctionFee().value());
        assertEquals("75", result.netSaleProceeds().value());
        assertNull(result.economicProfit().value());
        assertTrue(result.economicProfit().reasons().contains("MATERIAL_REFERENCE_INCOMPLETE"));
    }

    @Test
    void unknownInventoryDoesNotSuppressBuyAllAndZeroIsKnown() {
        var unknown = calculator.calculate(1, List.of(
                new ProcessingCalculator.Material(1, 2, null, 10L)),
                List.of(new ProcessingCalculator.Output(2, 1, 30L)));
        assertEquals("20", unknown.buyAllAcquisitionCost().value());
        assertEquals("9", unknown.economicProfit().value());
        assertNull(unknown.inventoryCashRequired().value());
        assertTrue(unknown.inventoryCashRequired().reasons().contains("INVENTORY_QUANTITY_UNKNOWN"));
        var zero = calculator.calculate(1, List.of(
                new ProcessingCalculator.Material(1, 2, 0, 10L)),
                List.of(new ProcessingCalculator.Output(2, 1, 30L)));
        assertEquals("20", zero.inventoryCashRequired().value());
        assertEquals("0", zero.ownedOpportunityCost().value());
    }

    @Test
    void unknownPriceDoesNotPreventKnownZeroCashOrKnownOutput() {
        var result = calculator.calculate(1, List.of(
                new ProcessingCalculator.Material(1, 1, 1, null)),
                List.of(new ProcessingCalculator.Output(2, 1, 40L)));
        assertNull(result.buyAllAcquisitionCost().value());
        assertEquals("0", result.inventoryCashRequired().value());
        assertNull(result.ownedOpportunityCost().value());
        assertEquals("38", result.netSaleProceeds().value());
        assertTrue(result.economicProfit().reasons().contains("MARKET_PRICE_UNKNOWN"));
    }

    @Test
    void exactIntegerArithmeticDoesNotOverflowAndInvalidInputsAreRejected() {
        var result = calculator.calculate(Long.MAX_VALUE, List.of(
                new ProcessingCalculator.Material(1, Integer.MAX_VALUE, 0, Long.MAX_VALUE)),
                List.of(new ProcessingCalculator.Output(2, 1, 1L)));
        assertEquals("182687704581292273005611906985006300878134575103",
                result.totalMaterialMarketValue().value());
        assertThrows(InvalidRequestException.class, () -> calculator.calculate(0, List.of(), List.of()));
        assertThrows(InvalidRequestException.class, () -> calculator.calculate(1,
                List.of(new ProcessingCalculator.Material(1, 0, 0, 1L)), List.of()));
        assertThrows(InvalidRequestException.class, () -> calculator.calculate(1,
                List.of(new ProcessingCalculator.Material(1, 1, -1, 1L)), List.of()));
    }

    @Test
    void comparesSellingOwnedOreWithProcessingAndDistinguishesStackRounding() {
        var result = calculator.compareSellVersusProcess(57,
                List.of(new ProcessingCalculator.Material(2772, 1, 57, 369L)),
                List.of(new ProcessingCalculator.Output(3575, 1, 460L)),
                true, true);

        assertEquals("351", result.sellingInputs().perCraft().value());
        assertEquals("437", result.processingOutputs().perCraft().value());
        assertEquals("86", result.processingAdvantagePerCraft().value());
        assertEquals("20007", result.sellingInputs().requestedCrafts().value());
        assertEquals("24909", result.processingOutputs().requestedCrafts().value());
        assertEquals("4902", result.processingAdvantageRequested().value());
        assertEquals("57", result.ownedCraftsAvailable().value());
        assertEquals("20007", result.sellingInputs().ownedStock().value());
        assertEquals("24909", result.processingOutputs().ownedStock().value());
        assertEquals("4902", result.processingAdvantageOwnedStock().value());
        assertEquals("4927", result.singleStackProcessingAdvantageRequested().value());
    }

    @Test
    void retainsUnknownInventoryAndMarketPricesInSellVersusProcessResults() {
        var result = calculator.compareSellVersusProcess(2,
                List.of(new ProcessingCalculator.Material(1, 2, null, 369L)),
                List.of(new ProcessingCalculator.Output(2, 1, null)),
                true, true);

        assertEquals("702", result.sellingInputs().perCraft().value());
        assertNull(result.processingOutputs().perCraft().value());
        assertTrue(result.processingOutputs().perCraft().reasons().contains("MARKET_PRICE_UNKNOWN"));
        assertNull(result.ownedCraftsAvailable().value());
        assertTrue(result.ownedCraftsAvailable().reasons().contains("INVENTORY_QUANTITY_UNKNOWN"));
        assertNull(result.processingAdvantageOwnedStock().value());
        assertTrue(result.processingAdvantageOwnedStock().reasons()
                .contains("INVENTORY_QUANTITY_UNKNOWN"));
    }

    @Test
    void processesMultipleInputsAndOutputsAndSellsOwnedRemainders() {
        var result = calculator.compareSellVersusProcess(4,
                List.of(
                        new ProcessingCalculator.Material(1, 2, 10, 100L),
                        new ProcessingCalculator.Material(2, 1, 4, 50L)),
                List.of(
                        new ProcessingCalculator.Output(3, 1, 200L),
                        new ProcessingCalculator.Output(4, 2, 100L)),
                true, true);

        assertEquals("238", result.sellingInputs().perCraft().value());
        assertEquals("380", result.processingOutputs().perCraft().value());
        assertEquals("142", result.processingAdvantagePerCraft().value());
        assertEquals("4", result.ownedCraftsAvailable().value());
        assertEquals("1142", result.sellingInputs().ownedStock().value());
        assertEquals("1710", result.processingOutputs().ownedStock().value());
        assertEquals("568", result.processingAdvantageOwnedStock().value());
    }
}
