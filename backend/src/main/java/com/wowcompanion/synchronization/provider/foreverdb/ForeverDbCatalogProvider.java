package com.wowcompanion.synchronization.provider.foreverdb;

import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider;
import com.wowcompanion.shared.domain.ProviderSource;
import com.wowcompanion.shared.domain.SyncCoverage;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class ForeverDbCatalogProvider implements SyncProvider {
    private static final int PAGE_SIZE = 100;
    private static final long MAXIMUM_CATALOG_RECORDS = 100_000;

    private final ForeverDbProviderProperties properties;
    private final ForeverDbApiClient client;
    private final ForeverDbRightsPolicy rightsPolicy;
    private final Clock clock;

    public ForeverDbCatalogProvider(
            ForeverDbProviderProperties properties,
            ForeverDbApiClient client,
            ForeverDbRightsPolicy rightsPolicy,
            Clock clock) {
        this.properties = properties;
        this.client = client;
        this.rightsPolicy = rightsPolicy;
        this.clock = clock;
    }

    @Override
    public String providerId() {
        return "FOREVERDB";
    }

    @Override
    public SyncWorkflow workflow() {
        return SyncWorkflow.CATALOG;
    }

    @Override
    public ProviderAvailability availability() {
        return properties.isConfigured()
                ? ProviderAvailability.READY
                : ProviderAvailability.NOT_CONFIGURED;
    }

    @Override
    public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
        Map<String, CatalogPublication.Item> items = new LinkedHashMap<>();
        Set<Integer> offsets = new HashSet<>();
        long total = -1;
        long rightsCleared = 0;
        long excludedRights = 0;
        long excludedContract = 0;
        long transportRecords = 0;
        int offset = 0;
        int pageNumber = 0;

        while (true) {
            if (!offsets.add(offset) || ++pageNumber > MAXIMUM_CATALOG_RECORDS / PAGE_SIZE) {
                throw invalid("FOREVERDB_CATALOG_PAGINATION_INVALID");
            }
            ForeverDbApiClient.ApiResponse response = client.get(
                    "/items",
                    Map.of("limit", Integer.toString(PAGE_SIZE),
                            "offset", Integer.toString(offset)));
            JsonNode data = response.data();
            if (!data.isArray()) {
                throw invalid("FOREVERDB_CATALOG_PAGE_INVALID");
            }
            long pageTotal = requiredLong(response.meta(), "total");
            long pageOffset = requiredLong(response.meta(), "offset");
            long pageLimit = requiredLong(response.meta(), "limit");
            if (pageTotal > MAXIMUM_CATALOG_RECORDS
                    || pageOffset != offset || pageLimit < 1 || pageLimit > PAGE_SIZE
                    || data.size() > pageLimit
                    || (long) offset + data.size() > pageTotal
                    || total >= 0 && total != pageTotal) {
                throw invalid("FOREVERDB_CATALOG_PAGINATION_INVALID");
            }
            total = pageTotal;
            if (offset < total && data.isEmpty()) {
                throw invalid("FOREVERDB_CATALOG_PAGINATION_INCOMPLETE");
            }
            JsonNode next = response.meta().get("next");
            if ((long) offset + data.size() < total && (next == null || next.isNull())) {
                throw invalid("FOREVERDB_CATALOG_PAGINATION_INCOMPLETE");
            }

            for (JsonNode record : data) {
                transportRecords++;
                ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(record);
                if (!assessment.reusable()) {
                    excludedRights++;
                    continue;
                }
                rightsCleared++;
                CatalogPublication.Item item = normalizeItem(record, assessment.sources());
                if (item == null) {
                    excludedContract++;
                    continue;
                }
                CatalogPublication.Item duplicate =
                        items.putIfAbsent(item.providerItemId(), item);
                if (duplicate != null) {
                    throw invalid("FOREVERDB_CATALOG_DUPLICATE_ID");
                }
            }

            offset += data.size();
            progress.report("FETCHING", (long) offset, total);
            if (offset >= total) {
                break;
            }
        }
        if (transportRecords != total) {
            throw invalid("FOREVERDB_CATALOG_PAGINATION_INCOMPLETE");
        }

        List<CatalogPublication.Item> normalizedItems = List.copyOf(items.values());
        SyncCoverage coverage = new SyncCoverage(
                transportRecords,
                rightsCleared,
                normalizedItems.size(),
                excludedRights,
                excludedContract);
        return new NormalizedBatch.CatalogBatch(
                providerId(),
                "ForeverDB.net",
                null,
                clock.instant(),
                true,
                false,
                normalizedItems,
                coverage);
    }

    static CatalogPublication.Item normalizeItem(
            JsonNode record, List<ForeverDbSource> sources) {
        JsonNode id = record.get("id");
        JsonNode name = record.get("name");
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()
                || id.longValue() <= 0 || name == null || !name.isString()
                || name.stringValue().isBlank()) {
            return null;
        }

        boolean sellPricePresent = record.has("sellPrice");
        Long sellPrice = null;
        if (sellPricePresent) {
            JsonNode value = record.get("sellPrice");
            if (value != null && !value.isNull()) {
                if (!value.isIntegralNumber() || !value.canConvertToLong()
                        || value.longValue() < 0) {
                    return null;
                }
                sellPrice = value.longValue();
            }
        }

        return new CatalogPublication.Item(
                null,
                Long.toString(id.longValue()),
                name.stringValue().trim(),
                sellPrice,
                ForeverDbRightsPolicy.sourceClassification(record, sources),
                "ForeverDB.net",
                sellPricePresent,
                sources.stream().map(ForeverDbCatalogProvider::toProviderSource).toList());
    }

    private static ProviderSource toProviderSource(ForeverDbSource source) {
        return new ProviderSource(source.key(), source.licence(), source.label(), source.url());
    }

    private static long requiredLong(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 0) {
            throw invalid("FOREVERDB_CATALOG_PAGINATION_INVALID");
        }
        return value.longValue();
    }

    private static SyncProviderException invalid(String code) {
        return new SyncProviderException(FailureClassification.INVALID_DATA, code, null);
    }
}
