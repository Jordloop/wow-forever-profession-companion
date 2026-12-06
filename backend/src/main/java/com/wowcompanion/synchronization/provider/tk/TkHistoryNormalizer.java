package com.wowcompanion.synchronization.provider.tk;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class TkHistoryNormalizer {
    private static final Duration WINDOW = Duration.ofDays(30);
    private static final int MAX_POINTS = 10000;
    private static final Logger LOGGER = LoggerFactory.getLogger(TkHistoryNormalizer.class);
    private final boolean acceptanceSamples;

    public TkHistoryNormalizer(@Value("${app.providers.tk.acceptance-samples:false}") boolean acceptanceSamples) {
        this.acceptanceSamples = acceptanceSamples;
    }

    public List<NormalizedBatch.HistoricalObservation> normalize(
            JsonNode response, long providerItemId, long canonicalItemId, Instant retrievedAt) {
        if (response == null || !response.isObject() || providerItemId <= 0
                || canonicalItemId <= 0 || retrievedAt == null) {
            throw invalid();
        }
        JsonNode house = response.get("house");
        JsonNode item = response.get("item");
        JsonNode fields = response.get("f");
        JsonNode series = response.get("series");
        if (house == null || !house.isObject()
                || !textEquals(house.get("key"), "us-2-111")
                || !textEquals(house.get("region"), "us")
                || !textEquals(house.get("faction"), "alliance")
                || requiredNumber(house.get("ruleset")) != 2
                || requiredNumber(house.get("grp")) != 2
                || requiredNumber(house.get("house")) != 111
                || item == null || !item.isObject()
                || requiredNumber(item.get("id")) != providerItemId
                || fields == null || !fields.isArray()
                || series == null || !series.isObject()) {
            throw invalid();
        }
        JsonNode times = series.get("t");
        if (times == null || !times.isArray() || times.size() > MAX_POINTS) {
            throw invalid();
        }
        Set<String> names = new HashSet<>();
        for (JsonNode field : fields) {
            if (!field.isString() || field.stringValue().isBlank()
                    || !names.add(field.stringValue())) {
                throw invalid();
            }
            JsonNode values = series.get(field.stringValue());
            if (values == null || !values.isArray() || values.size() != times.size()) {
                throw invalid();
            }
        }
        for (String name : List.of("ask", "median", "listed", "listings")) {
            if (!names.contains(name)) {
                throw invalid();
            }
        }
        List<NormalizedBatch.HistoricalObservation> observations = new ArrayList<>();
        Instant previous = null;
        Instant retainFrom = retrievedAt.minus(WINDOW);
        for (int i = 0; i < times.size(); i++) {
            long timestamp = requiredNumber(times.get(i));
            if (timestamp <= 0) {
                throw invalid();
            }
            Instant observedAt = Instant.ofEpochMilli(timestamp);
            if (observedAt.isAfter(retrievedAt)
                    || previous != null && !observedAt.isAfter(previous)) {
                throw invalid();
            }
            previous = observedAt;
            Long ask = nullableNumber(series.get("ask").get(i));
            Long median = nullableNumber(series.get("median").get(i));
            Long supply = nullableNumber(series.get("listed").get(i));
            Long listings = nullableNumber(series.get("listings").get(i));
            if (ask != null && median != null && median < ask
                    || supply != null && listings != null && listings > supply) {
                throw invalid();
            }
            if (!observedAt.isBefore(retainFrom)) {
                observations.add(new NormalizedBatch.HistoricalObservation(
                        canonicalItemId, observedAt, ask, null, median, null,
                        listings, supply, supply != null, "TK_UNIT_WEIGHTED_MEDIAN",
                        "Auction House TK"));
            }
        }
        if (acceptanceSamples) {
            LOGGER.info("TK history source providerItemId={} receivedPoints={} retainedPoints={} retrievedAt={}",
                    providerItemId, times.size(), observations.size(), retrievedAt);
            observations.stream().limit(3).forEach(point ->
                    LOGGER.info("TK history sample observedAt={} ask={} median={} listings={} units={}",
                            point.observedAt(), point.minimumUnitPriceCopper(),
                            point.quantityWeightedMedianCopper(), point.listingCount(), point.totalSupply()));
        }
        return List.copyOf(observations);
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
                FailureClassification.INVALID_DATA, "TK_HISTORY_RESPONSE_INVALID", null);
    }
}
