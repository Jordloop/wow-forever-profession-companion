package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class TkCurrentMarketNormalizer {
    private static final String PROVENANCE = "Auction House TK";
    private static final MarketIdentity MARKET = new MarketIdentity("US", "Normal", "Alliance");
    private static final Logger LOGGER = LoggerFactory.getLogger(TkCurrentMarketNormalizer.class);
    private final TkIdentityResolver identities;
    private final boolean acceptanceSamples;

    public TkCurrentMarketNormalizer(TkIdentityResolver identities,
            @Value("${app.providers.tk.acceptance-samples:false}") boolean acceptanceSamples) {
        this.identities = identities;
        this.acceptanceSamples = acceptanceSamples;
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
        if (acceptanceSamples) {
            LOGGER.info("TK source overview observedAt={} items={} listings={} units={}",
                    observedAt, rows.size(), totalListings, totalSupply);
        }
        TkIdentityResolver.Resolution resolution;
        try {
            resolution = identities.resolve(providerItems);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        List<NormalizedBatch.MarketAggregate> aggregates = new ArrayList<>();
        List<NormalizedBatch.ProviderIdentity> automaticMappings = new ArrayList<>();
        List<SourceItem> sourceItems = new ArrayList<>();
        for (int i = 0; i < numbers.size(); i++) {
            Numbers values = numbers.get(i);
            TkIdentityResolver.Entry identity = resolution.entries().get(i);
            sourceItems.add(new SourceItem(identity.providerItemId(), identity.providerName(), values));
            if (!identity.resolved()) {
                continue;
            }
            if (identity.status() == TkIdentityResolver.Status.AUTO_MATCH) {
                automaticMappings.add(new NormalizedBatch.ProviderIdentity(
                        identity.providerItemId(), identity.canonicalItemId()));
            }
            if (acceptanceSamples && aggregates.size() < 3) {
                LOGGER.info("TK source sample providerItemId={} canonicalItemId={} ask={} median={} listings={} units={}",
                        identity.providerItemId(), identity.canonicalItemId(), values.ask(), values.median(),
                        values.listings(), values.supply());
            }
            aggregates.add(new NormalizedBatch.MarketAggregate(
                    identity.canonicalItemId(),
                    values.ask(), null, values.median(), null, values.listings(),
                    values.supply(), true, true, "TK_UNIT_WEIGHTED_MEDIAN", PROVENANCE));
        }
        return new Result(resolution, new NormalizedBatch.CurrentMarketBatch(
                "TK", PROVENANCE, observedAt, retrievedAt, true, false,
                MARKET, false, false, List.of(), aggregates,
                new NormalizedBatch.MarketMappingCoverage(
                        sourceItems.size(), aggregates.size(),
                        sourceFingerprint(sourceItems), automaticMappings)));
    }

    private static String sourceFingerprint(List<SourceItem> items) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            items.stream().sorted(Comparator.comparingLong(SourceItem::id)).forEach(item -> {
                write(digest, item.id());
                write(digest, item.name());
                write(digest, item.numbers().ask());
                write(digest, item.numbers().median());
                write(digest, item.numbers().supply());
                write(digest, item.numbers().listings());
            });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to fingerprint TK source data.", exception);
        }
    }

    private static void write(MessageDigest digest, Object value) {
        byte[] bytes = value == null ? null : value.toString().getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes == null ? -1 : bytes.length).array());
        if (bytes != null) {
            digest.update(bytes);
        }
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

    private record SourceItem(long id, String name, Numbers numbers) {}

    public record Result(TkIdentityResolver.Resolution identities,
                         NormalizedBatch.CurrentMarketBatch batch) {}
}
