package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class TkCurrentMarketNormalizer {
    private static final String PROVENANCE = "Auction House TK";
    private static final MarketIdentity MARKET = new MarketIdentity("US", "Normal", "Alliance");
    private final TkIdentityResolver identities;

    public TkCurrentMarketNormalizer(TkIdentityResolver identities) {
        this.identities = identities;
    }

    public Result normalize(JsonNode response, Instant retrievedAt) {
        if (response == null || !response.isObject() || retrievedAt == null) {
            throw invalid();
        }
        JsonNode house = response.get("house");
        JsonNode rows = response.get("items");
        JsonNode fields = response.get("f");
        if (house == null || !house.isObject() || rows == null || !rows.isArray()
                || fields == null || !fields.isArray()
                || !textEquals(house.get("key"), "us-2-111")
                || !textEquals(house.get("region"), "us")
                || !textEquals(house.get("faction"), "alliance")
                || requiredNumber(house.get("ruleset")) != 2
                || requiredNumber(house.get("grp")) != 2
                || requiredNumber(house.get("house")) != 111) {
            throw invalid();
        }
        long timestamp = requiredNumber(response.get("t"));
        if (timestamp <= 0 || timestamp != requiredNumber(house.get("snapshot"))) {
            throw invalid();
        }
        Instant observedAt = Instant.ofEpochMilli(timestamp);
        if (observedAt.isAfter(retrievedAt)
                || requiredNumber(house.get("items")) != rows.size()) {
            throw invalid();
        }
        Map<String, Integer> indices = new HashMap<>();
        for (int i = 0; i < fields.size(); i++) {
            JsonNode field = fields.get(i);
            if (field == null || !field.isString() || field.stringValue().isBlank()
                    || indices.putIfAbsent(field.stringValue(), i) != null) {
                throw invalid();
            }
        }
        for (String required : List.of("ask", "median", "listed", "listings")) {
            if (!indices.containsKey(required)) {
                throw invalid();
            }
        }
        List<TkIdentityResolver.ProviderItem> providerItems = new ArrayList<>();
        List<Numbers> numbers = new ArrayList<>();
        long totalSupply = 0;
        long totalListings = 0;
        for (JsonNode row : rows) {
            if (!row.isObject()) {
                throw invalid();
            }
            long id = requiredNumber(row.get("id"));
            JsonNode name = row.get("name");
            JsonNode values = row.get("o");
            if (id <= 0 || name != null && !name.isNull() && !name.isString()
                    || values == null || !values.isArray() || values.size() != fields.size()) {
                throw invalid();
            }
            Long ask = nullableNumber(values.get(indices.get("ask")));
            Long median = nullableNumber(values.get(indices.get("median")));
            long supply = requiredNumber(values.get(indices.get("listed")));
            long listings = requiredNumber(values.get(indices.get("listings")));
            if (ask != null && median != null && median < ask || listings > supply) {
                throw invalid();
            }
            try {
                totalSupply = Math.addExact(totalSupply, supply);
                totalListings = Math.addExact(totalListings, listings);
            } catch (ArithmeticException exception) {
                throw invalid();
            }
            providerItems.add(new TkIdentityResolver.ProviderItem(
                    id, name == null || name.isNull() ? null : name.stringValue()));
            numbers.add(new Numbers(ask, median, supply, listings));
        }
        if (totalSupply != requiredNumber(house.get("units"))
                || totalListings != requiredNumber(house.get("listings"))) {
            throw invalid();
        }
        TkIdentityResolver.Resolution resolution;
        try {
            resolution = identities.resolve(providerItems);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (!resolution.complete()) {
            return new Result(resolution, null);
        }
        List<NormalizedBatch.MarketAggregate> aggregates = new ArrayList<>();
        for (int i = 0; i < numbers.size(); i++) {
            Numbers values = numbers.get(i);
            aggregates.add(new NormalizedBatch.MarketAggregate(
                    resolution.entries().get(i).canonicalItemId(),
                    values.ask(), null, values.median(), null, values.listings(),
                    values.supply(), true, true, "TK_UNIT_WEIGHTED_MEDIAN", PROVENANCE));
        }
        return new Result(resolution, new NormalizedBatch.CurrentMarketBatch(
                "TK", PROVENANCE, observedAt, retrievedAt, true, false,
                MARKET, false, false, List.of(), aggregates));
    }

    private static boolean textEquals(JsonNode value, String expected) {
        return value != null && value.isString() && expected.equals(value.stringValue());
    }

    private static Long nullableNumber(JsonNode value) {
        return value == null || value.isNull() ? null : requiredNumber(value);
    }

    private static long requiredNumber(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 0) {
            throw invalid();
        }
        return value.longValue();
    }

    private static SyncProviderException invalid() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA, "TK_CURRENT_RESPONSE_INVALID", null);
    }

    private record Numbers(Long ask, Long median, long supply, long listings) {}

    public record Result(TkIdentityResolver.Resolution identities,
                         NormalizedBatch.CurrentMarketBatch batch) {}
}
