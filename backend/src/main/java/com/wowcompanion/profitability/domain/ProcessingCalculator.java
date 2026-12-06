package com.wowcompanion.profitability.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.wowcompanion.shared.application.InvalidRequestException;

public final class ProcessingCalculator {
    public record Amount(String value, List<String> reasons) {
        public Amount {
            reasons = List.copyOf(reasons);
        }
    }

    public record Material(long itemId, Integer perCraft, Integer owned, Long price) {}
    public record Output(long itemId, Integer perCraft, Long price) {}
    public record SaleProceeds(
            Amount perCraft,
            Amount singleStackPerCraft,
            Amount requestedCrafts,
            Amount singleStackRequestedCrafts,
            Amount ownedStock,
            Amount singleStackOwnedStock) {}
    public record SellVersusProcess(
            Amount ownedCraftsAvailable,
            SaleProceeds sellingInputs,
            SaleProceeds processingOutputs,
            Amount processingAdvantagePerCraft,
            Amount singleStackProcessingAdvantagePerCraft,
            Amount processingAdvantageRequested,
            Amount singleStackProcessingAdvantageRequested,
            Amount processingAdvantageOwnedStock,
            Amount singleStackProcessingAdvantageOwnedStock) {}
    public record MaterialResult(long itemId, Amount required, Amount owned, Amount additionalNeeded,
                                 Amount marketValue, Amount cashRequired, Amount opportunityCost) {}
    public record OutputResult(long itemId, Amount quantity, Amount gross, Amount fee, Amount net) {}
    public record Result(List<MaterialResult> materials, List<OutputResult> outputs,
                         Amount totalMaterialMarketValue, Amount buyAllAcquisitionCost,
                         Amount inventoryCashRequired, Amount ownedOpportunityCost,
                         Amount grossOutputValue, Amount auctionFee, Amount netSaleProceeds,
                         Amount economicProfit) {}
    private record SaleLine(long itemId, Amount quantity, Long price) {}
    private record SaleAmounts(Amount perUnitRounding, Amount singleStackRounding) {}

    public Result calculate(long batches, List<Material> materials, List<Output> outputs) {
        return calculate(batches, materials, outputs, !materials.isEmpty());
    }

    public Result calculate(long batches, List<Material> materials, List<Output> outputs,
                            boolean materialReferenceComplete) {
        if (batches < 1) {
            throw new InvalidRequestException("CRAFT_BATCHES_INVALID", "Craft batches must be positive.");
        }
        Set<Long> materialIds = new LinkedHashSet<>();
        Set<Long> outputIds = new LinkedHashSet<>();
        List<MaterialResult> materialResults = new ArrayList<>();
        for (Material material : materials) {
            if (material.itemId() <= 0 || !materialIds.add(material.itemId())
                    || material.perCraft() != null && material.perCraft() <= 0
                    || material.owned() != null && material.owned() < 0
                    || material.price() != null && material.price() < 0) {
                throw invalidReference();
            }
            Amount required = quantity(material.perCraft(), batches);
            Amount owned = material.owned() == null
                    ? unavailable("INVENTORY_QUANTITY_UNKNOWN")
                    : known(BigInteger.valueOf(material.owned()));
            Amount consumed = min(required, owned);
            Amount additional = subtract(required, consumed);
            materialResults.add(new MaterialResult(material.itemId(), required, owned, additional,
                    value(required, material.price()), value(additional, material.price()),
                    value(consumed, material.price())));
        }
        List<OutputResult> outputResults = new ArrayList<>();
        for (Output output : outputs) {
            if (output.itemId() <= 0 || !outputIds.add(output.itemId())
                    || output.perCraft() != null && output.perCraft() <= 0
                    || output.price() != null && output.price() < 0) {
                throw invalidReference();
            }
            Amount quantity = quantity(output.perCraft(), batches);
            Amount gross = value(quantity, output.price());
            Amount fee = gross.value() == null ? gross : known(EconomicPolicy.saleCut(number(gross)));
            outputResults.add(new OutputResult(output.itemId(), quantity, gross, fee, subtract(gross, fee)));
        }
        Amount materialValue = materialReferenceComplete
                ? sum(materialResults.stream().map(MaterialResult::marketValue).toList())
                : unavailable("MATERIAL_REFERENCE_INCOMPLETE");
        Amount cash = materialReferenceComplete
                ? sum(materialResults.stream().map(MaterialResult::cashRequired).toList())
                : unavailable("MATERIAL_REFERENCE_INCOMPLETE");
        Amount opportunity = materialReferenceComplete
                ? sum(materialResults.stream().map(MaterialResult::opportunityCost).toList())
                : unavailable("MATERIAL_REFERENCE_INCOMPLETE");
        Amount gross = outputs.isEmpty() ? unavailable("OUTPUT_REFERENCE_UNKNOWN")
                : sum(outputResults.stream().map(OutputResult::gross).toList());
        Amount fee = outputs.isEmpty() ? unavailable("OUTPUT_REFERENCE_UNKNOWN")
                : sum(outputResults.stream().map(OutputResult::fee).toList());
        Amount net = outputs.isEmpty() ? unavailable("OUTPUT_REFERENCE_UNKNOWN")
                : sum(outputResults.stream().map(OutputResult::net).toList());
        return new Result(List.copyOf(materialResults), List.copyOf(outputResults), materialValue,
                materialValue, cash, opportunity, gross, fee, net, subtract(net, materialValue));
    }

    public SellVersusProcess compareSellVersusProcess(
            long batches,
            List<Material> materials,
            List<Output> outputs,
            boolean materialReferenceComplete,
            boolean outputReferenceComplete) {
        if (batches < 1) {
            throw new InvalidRequestException("CRAFT_BATCHES_INVALID", "Craft batches must be positive.");
        }
        validateSaleReferences(materials, outputs);

        Amount ownedCrafts = materialReferenceComplete
                ? ownedCraftCount(materials)
                : unavailable("MATERIAL_REFERENCE_INCOMPLETE");
        SaleProceeds sellingInputs = inputSaleProceeds(
                materials, batches, materialReferenceComplete);
        SaleProceeds processingOutputs = outputSaleProceeds(
                materials, outputs, batches, ownedCrafts,
                materialReferenceComplete, outputReferenceComplete);
        return new SellVersusProcess(
                ownedCrafts,
                sellingInputs,
                processingOutputs,
                subtract(processingOutputs.perCraft(), sellingInputs.perCraft()),
                subtract(processingOutputs.singleStackPerCraft(), sellingInputs.singleStackPerCraft()),
                subtract(processingOutputs.requestedCrafts(), sellingInputs.requestedCrafts()),
                subtract(processingOutputs.singleStackRequestedCrafts(),
                        sellingInputs.singleStackRequestedCrafts()),
                subtract(processingOutputs.ownedStock(), sellingInputs.ownedStock()),
                subtract(processingOutputs.singleStackOwnedStock(), sellingInputs.singleStackOwnedStock()));
    }

    private static SaleProceeds inputSaleProceeds(
            List<Material> materials, long batches, boolean referenceComplete) {
        List<SaleLine> perCraft = materials.stream()
                .map(material -> new SaleLine(material.itemId(),
                        quantity(material.perCraft(), 1), material.price()))
                .toList();
        List<SaleLine> requested = materials.stream()
                .map(material -> new SaleLine(material.itemId(),
                        quantity(material.perCraft(), batches), material.price()))
                .toList();
        List<SaleLine> owned = materials.stream()
                .map(material -> new SaleLine(material.itemId(),
                        material.owned() == null
                                ? unavailable("INVENTORY_QUANTITY_UNKNOWN")
                                : known(BigInteger.valueOf(material.owned())),
                        material.price()))
                .toList();
        SaleAmounts perCraftAmounts = saleAmounts(perCraft, referenceComplete);
        SaleAmounts requestedAmounts = saleAmounts(requested, referenceComplete);
        SaleAmounts ownedAmounts = saleAmounts(owned, referenceComplete);
        return new SaleProceeds(
                perCraftAmounts.perUnitRounding(), perCraftAmounts.singleStackRounding(),
                requestedAmounts.perUnitRounding(), requestedAmounts.singleStackRounding(),
                ownedAmounts.perUnitRounding(), ownedAmounts.singleStackRounding());
    }

    private static SaleProceeds outputSaleProceeds(
            List<Material> materials,
            List<Output> outputs,
            long batches,
            Amount ownedCrafts,
            boolean materialReferenceComplete,
            boolean outputReferenceComplete) {
        boolean outputComplete = outputReferenceComplete && !outputs.isEmpty();
        List<SaleLine> perCraft = outputs.stream()
                .map(output -> new SaleLine(output.itemId(),
                        quantity(output.perCraft(), 1), output.price()))
                .toList();
        List<SaleLine> requested = outputs.stream()
                .map(output -> new SaleLine(output.itemId(),
                        quantity(output.perCraft(), batches), output.price()))
                .toList();
        List<SaleLine> owned = new ArrayList<>();
        if (materialReferenceComplete && outputComplete) {
            for (Output output : outputs) {
                owned.add(new SaleLine(output.itemId(),
                        quantity(output.perCraft(), ownedCrafts), output.price()));
            }
            for (Material material : materials) {
                Amount ownedQuantity = material.owned() == null
                        ? unavailable("INVENTORY_QUANTITY_UNKNOWN")
                        : known(BigInteger.valueOf(material.owned()));
                Amount consumed = quantity(material.perCraft(), ownedCrafts);
                owned.add(new SaleLine(material.itemId(),
                        subtract(ownedQuantity, consumed), material.price()));
            }
            owned = mergeSaleLines(owned);
        }
        SaleAmounts perCraftAmounts = saleAmounts(perCraft, outputComplete);
        SaleAmounts requestedAmounts = saleAmounts(requested, outputComplete);
        SaleAmounts ownedAmounts = saleAmounts(owned, outputComplete && materialReferenceComplete);
        return new SaleProceeds(
                perCraftAmounts.perUnitRounding(), perCraftAmounts.singleStackRounding(),
                requestedAmounts.perUnitRounding(), requestedAmounts.singleStackRounding(),
                ownedAmounts.perUnitRounding(), ownedAmounts.singleStackRounding());
    }

    private static SaleAmounts saleAmounts(List<SaleLine> lines, boolean referenceComplete) {
        if (!referenceComplete || lines.isEmpty()) {
            Amount unavailable = unavailable("SALE_REFERENCE_INCOMPLETE");
            return new SaleAmounts(unavailable, unavailable);
        }
        Amount perUnitTotal = known(BigInteger.ZERO);
        Amount singleStackTotal = known(BigInteger.ZERO);
        for (SaleLine line : lines) {
            perUnitTotal = add(perUnitTotal, saleValue(line.quantity(), line.price(), true));
            singleStackTotal = add(singleStackTotal, saleValue(line.quantity(), line.price(), false));
        }
        return new SaleAmounts(perUnitTotal, singleStackTotal);
    }

    private static Amount saleValue(Amount quantity, Long unitPrice, boolean perUnitRounding) {
        if (quantity.value() == null) return quantity;
        if (number(quantity).signum() == 0) return known(BigInteger.ZERO);
        if (unitPrice == null) return unavailable("MARKET_PRICE_UNKNOWN");
        BigInteger gross = number(quantity).multiply(BigInteger.valueOf(unitPrice));
        BigInteger fee = perUnitRounding
                ? EconomicPolicy.saleCut(BigInteger.valueOf(unitPrice)).multiply(number(quantity))
                : EconomicPolicy.saleCut(gross);
        return known(gross.subtract(fee));
    }

    private static Amount ownedCraftCount(List<Material> materials) {
        if (materials.isEmpty()) return unavailable("MATERIAL_REFERENCE_INCOMPLETE");
        BigInteger minimum = null;
        Set<String> reasons = new LinkedHashSet<>();
        for (Material material : materials) {
            if (material.perCraft() == null) reasons.add("REFERENCE_QUANTITY_UNKNOWN");
            if (material.owned() == null) reasons.add("INVENTORY_QUANTITY_UNKNOWN");
            if (material.perCraft() != null && material.owned() != null) {
                BigInteger possible = BigInteger.valueOf(material.owned())
                        .divide(BigInteger.valueOf(material.perCraft()));
                minimum = minimum == null ? possible : minimum.min(possible);
            }
        }
        if (!reasons.isEmpty()) return new Amount(null, List.copyOf(reasons));
        return known(minimum == null ? BigInteger.ZERO : minimum);
    }

    private static List<SaleLine> mergeSaleLines(List<SaleLine> lines) {
        List<SaleLine> merged = new ArrayList<>();
        for (SaleLine line : lines) {
            int existingIndex = -1;
            for (int index = 0; index < merged.size(); index++) {
                if (merged.get(index).itemId() == line.itemId()) {
                    existingIndex = index;
                    break;
                }
            }
            if (existingIndex < 0) {
                merged.add(line);
            } else {
                SaleLine existing = merged.get(existingIndex);
                merged.set(existingIndex, new SaleLine(
                        existing.itemId(), add(existing.quantity(), line.quantity()), existing.price()));
            }
        }
        return List.copyOf(merged);
    }

    private static void validateSaleReferences(List<Material> materials, List<Output> outputs) {
        Set<Long> materialIds = new LinkedHashSet<>();
        Set<Long> outputIds = new LinkedHashSet<>();
        for (Material material : materials) {
            if (material.itemId() <= 0 || !materialIds.add(material.itemId())
                    || material.perCraft() != null && material.perCraft() <= 0
                    || material.owned() != null && material.owned() < 0
                    || material.price() != null && material.price() < 0) {
                throw invalidReference();
            }
        }
        for (Output output : outputs) {
            if (output.itemId() <= 0 || !outputIds.add(output.itemId())
                    || output.perCraft() != null && output.perCraft() <= 0
                    || output.price() != null && output.price() < 0) {
                throw invalidReference();
            }
        }
    }

    private static Amount quantity(Integer perCraft, long batches) {
        return perCraft == null ? unavailable("REFERENCE_QUANTITY_UNKNOWN")
                : known(BigInteger.valueOf(perCraft).multiply(BigInteger.valueOf(batches)));
    }

    private static Amount quantity(Integer perCraft, BigInteger batches) {
        return perCraft == null ? unavailable("REFERENCE_QUANTITY_UNKNOWN")
                : known(BigInteger.valueOf(perCraft).multiply(batches));
    }

    private static Amount quantity(Integer perCraft, Amount batches) {
        return batches.value() == null
                ? new Amount(null, batches.reasons())
                : quantity(perCraft, number(batches));
    }

    private static Amount value(Amount quantity, Long price) {
        if (quantity.value() == null) return quantity;
        if (number(quantity).signum() == 0) return known(BigInteger.ZERO);
        return price == null ? unavailable("MARKET_PRICE_UNKNOWN")
                : known(number(quantity).multiply(BigInteger.valueOf(price)));
    }

    private static Amount min(Amount left, Amount right) {
        if (left.value() == null || right.value() == null) return combineReasons(left, right);
        return known(number(left).min(number(right)));
    }

    private static Amount subtract(Amount left, Amount right) {
        if (left.value() == null || right.value() == null) return combineReasons(left, right);
        return known(number(left).subtract(number(right)));
    }

    private static Amount add(Amount left, Amount right) {
        if (left.value() == null || right.value() == null) return combineReasons(left, right);
        return known(number(left).add(number(right)));
    }

    private static Amount sum(List<Amount> amounts) {
        BigInteger total = BigInteger.ZERO;
        Set<String> reasons = new LinkedHashSet<>();
        for (Amount amount : amounts) {
            if (amount.value() == null) reasons.addAll(amount.reasons());
            else total = total.add(number(amount));
        }
        return reasons.isEmpty() ? known(total) : new Amount(null, List.copyOf(reasons));
    }

    private static Amount combineReasons(Amount left, Amount right) {
        Set<String> reasons = new LinkedHashSet<>(left.reasons());
        reasons.addAll(right.reasons());
        return new Amount(null, List.copyOf(reasons));
    }

    private static Amount known(BigInteger value) {
        return new Amount(value.toString(), List.of());
    }

    private static Amount unavailable(String reason) {
        return new Amount(null, List.of(reason));
    }

    private static BigInteger number(Amount amount) {
        return new BigInteger(amount.value());
    }

    private static InvalidRequestException invalidReference() {
        return new InvalidRequestException("PROFITABILITY_REFERENCE_INVALID",
                "The calculation contains an invalid reference value.");
    }
}
