package com.wowcompanion.synchronization.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class MarketDataAggregator {
    public static final String MEDIAN_METHOD =
            "LISTING_RECORD_FLOOR_AND_QUANTITY_WEIGHTED_LOWER_MEDIAN";

    private MarketDataAggregator() {}

    public static List<NormalizedBatch.MarketAggregate> aggregate(
            List<NormalizedBatch.MarketListing> listings,
            boolean coverageComplete,
            boolean maximumPriceVerified,
            String provenance) {
        Map<Long, List<NormalizedBatch.MarketListing>> byItem = new TreeMap<>();
        for (NormalizedBatch.MarketListing listing : listings) {
            byItem.computeIfAbsent(listing.canonicalItemId(), ignored -> new ArrayList<>())
                    .add(listing);
        }

        return byItem.entrySet().stream()
                .map(entry -> aggregateItem(
                        entry.getKey(),
                        entry.getValue(),
                        coverageComplete,
                        maximumPriceVerified,
                        provenance))
                .toList();
    }

    private static NormalizedBatch.MarketAggregate aggregateItem(
            long itemId,
            List<NormalizedBatch.MarketListing> listings,
            boolean coverageComplete,
            boolean maximumPriceVerified,
            String provenance) {
        List<Long> prices = listings.stream()
                .map(NormalizedBatch.MarketListing::unitPriceCopper)
                .sorted()
                .toList();
        long minimum = prices.get(0);
        long listingMedian = median(prices);

        boolean quantitiesKnown = listings.stream()
                .allMatch(listing -> listing.availableQuantity() != null);
        Long totalSupply = null;
        Long quantityMedian = null;
        if (quantitiesKnown) {
            long total = 0;
            List<WeightedPrice> weightedPrices = new ArrayList<>(listings.size());
            for (NormalizedBatch.MarketListing listing : listings) {
                total = Math.addExact(total, listing.availableQuantity());
                weightedPrices.add(new WeightedPrice(
                        listing.unitPriceCopper(), listing.availableQuantity()));
            }
            totalSupply = total;
            quantityMedian = weightedMedian(weightedPrices, total);
        }

        Long maximum = maximumPriceVerified && coverageComplete
                ? prices.get(prices.size() - 1)
                : null;
        return new NormalizedBatch.MarketAggregate(
                itemId,
                minimum,
                listingMedian,
                quantityMedian,
                maximum,
                (long) listings.size(),
                totalSupply,
                quantitiesKnown,
                coverageComplete,
                MEDIAN_METHOD,
                provenance);
    }

    private static long median(List<Long> sortedPrices) {
        int middle = sortedPrices.size() / 2;
        if ((sortedPrices.size() & 1) == 1) {
            return sortedPrices.get(middle);
        }
        return BigInteger.valueOf(sortedPrices.get(middle - 1))
                .add(BigInteger.valueOf(sortedPrices.get(middle)))
                .divide(BigInteger.TWO)
                .longValueExact();
    }

    private static long weightedMedian(List<WeightedPrice> prices, long totalQuantity) {
        prices.sort(Comparator.comparingLong(WeightedPrice::price));
        long threshold = totalQuantity / 2 + totalQuantity % 2;
        long cumulative = 0;
        for (WeightedPrice price : prices) {
            cumulative = Math.addExact(cumulative, price.quantity());
            if (cumulative >= threshold) {
                return price.price();
            }
        }
        throw new IllegalStateException("Weighted market median could not be calculated.");
    }

    private record WeightedPrice(long price, long quantity) {}
}
