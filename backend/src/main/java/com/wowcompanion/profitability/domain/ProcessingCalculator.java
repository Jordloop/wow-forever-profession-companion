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
    public record MaterialResult(long itemId, Amount required, Amount owned, Amount additionalNeeded,
                                 Amount marketValue, Amount cashRequired, Amount opportunityCost) {}
    public record OutputResult(long itemId, Amount quantity, Amount gross, Amount fee, Amount net) {}
    public record Result(List<MaterialResult> materials, List<OutputResult> outputs,
                         Amount totalMaterialMarketValue, Amount buyAllAcquisitionCost,
                         Amount inventoryCashRequired, Amount ownedOpportunityCost,
                         Amount grossOutputValue, Amount auctionFee, Amount netSaleProceeds,
                         Amount economicProfit) {}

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

    private static Amount quantity(Integer perCraft, long batches) {
        return perCraft == null ? unavailable("REFERENCE_QUANTITY_UNKNOWN")
                : known(BigInteger.valueOf(perCraft).multiply(BigInteger.valueOf(batches)));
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
