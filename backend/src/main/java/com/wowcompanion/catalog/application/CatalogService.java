package com.wowcompanion.catalog.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.wowcompanion.reference.application.CanonicalReferenceIdentity;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import com.wowcompanion.catalog.persistence.CatalogRepository;
import com.wowcompanion.shared.application.ProviderSourceMetadata;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogService implements CatalogPublication, EffectiveRecipeRead {
    private static final int MAX_RESOLUTION_BATCH_SIZE = 500;
    private final CatalogRepository repository;
    private final CatalogLookup catalogLookup;
    private final ReferenceEffectiveRead referenceRead;

    public CatalogService(
            CatalogRepository repository,
            CatalogLookup catalogLookup,
            ReferenceEffectiveRead referenceRead) {
        this.repository = repository;
        this.catalogLookup = catalogLookup;
        this.referenceRead = referenceRead;
    }

    public List<Map<String, Object>> items(String query) {
        return repository.searchItems(query).stream().map(CatalogService::itemView).toList();
    }

    public List<Map<String, Object>> items(String query, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new InvalidRequestException("CATALOG_PAGE_INVALID",
                    "Catalog pages must use a limit from 1 to 100 and a non-negative offset.");
        }
        return repository.searchItems(query, limit, offset).stream().map(CatalogService::itemView).toList();
    }

    public Map<String, Object> item(long canonicalId) {
        return repository.findItem(canonicalId).stream().findFirst()
                .map(CatalogService::itemView)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "CATALOG_ITEM_NOT_FOUND", "The catalog item was not found."));
    }

    private static Map<String, Object> itemView(Map<String, Object> record) {
        Map<String, Object> result = new LinkedHashMap<>(record);
        result.put("sources", ProviderSourceMetadata.fromJson(
                stringValue(result.remove("sourceLicenseMetadata"))));
        result.put("vendorSellSources", ProviderSourceMetadata.fromJson(
                stringValue(result.remove("vendorSellLicenseMetadata"))));
        return java.util.Collections.unmodifiableMap(result);
    }

    public List<Map<String, Object>> recipes(String profession) {
        List<Map<String, Object>> records = repository.searchRecipes(profession);
        List<ReferenceEffectiveRead.Subject> subjects = records.stream()
                .map(record -> recipeSubject(record))
                .toList();
        Map<ReferenceEffectiveRead.Identity, ReferenceEffectiveRead.ResolvedSubject> resolved =
                referenceRead.resolveBatch(subjects).stream()
                        .collect(Collectors.toMap(
                                ReferenceEffectiveRead.ResolvedSubject::identity, subject -> subject));

        Set<Long> effectiveItemIds = records.stream()
                .map(record -> resolved.get(recipeIdentity(record)).fields().get("outputItemId"))
                .map(ReferenceEffectiveRead.FieldValue::effectiveValue)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::longValue)
                .collect(Collectors.toSet());
        Map<Long, CatalogLookup.Item> outputItems = loadCanonicalItems(effectiveItemIds);

        List<Map<String, Object>> effectiveRecipes = new ArrayList<>(records.size());
        for (Map<String, Object> record : records) {
            ReferenceEffectiveRead.ResolvedSubject subject = resolved.get(recipeIdentity(record));
            Map<String, Object> result = new LinkedHashMap<>(record);
            result.put("sources", ProviderSourceMetadata.fromJson(
                    stringValue(result.remove("sourceLicenseMetadata"))));
            result.put("trainingRequirements", ProviderSourceMetadata.stringsFromJson(
                    stringValue(result.remove("trainingRequirements"))));
            result.put("effectiveFields", subject.fields());
            result.put("name", effectiveValue(subject, "name"));
            result.put("learnedSkill", effectiveValue(subject, "learnedSkill"));
            result.put("outputQuantity", effectiveValue(subject, "outputQuantity"));
            Object effectiveItemId = effectiveValue(subject, "outputItemId");
            result.put("outputItemId", effectiveItemId);
            CatalogLookup.Item item = effectiveItemId instanceof Number number
                    ? outputItems.get(number.longValue()) : null;
            result.put("outputItemName", item == null ? null : item.name());
            result.put("outputItemSourceProvider", item == null ? null : item.sourceProvider());
            result.put("outputItemSourceObservedAt",
                    item == null ? null : item.sourceObservedAt());
            result.put("outputItemRetrievedAt", item == null ? null : item.retrievedAt());
            result.put("verificationStatus", null);
            result.put("provenance", null);
            effectiveRecipes.add(result);
        }
        effectiveRecipes.sort(Comparator
                .comparing((Map<String, Object> record) ->
                        numberValue(record.get("learnedSkill")),
                        Comparator.nullsFirst(Integer::compareTo))
                .thenComparing(record -> stringValue(record.get("name")),
                        Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(record -> stringValue(record.get("id"))));
        return List.copyOf(effectiveRecipes);
    }

    public List<Map<String, Object>> recipeMaterials(String recipeId) {
        List<Map<String, Object>> records = repository.recipeMaterials(recipeId);
        List<ReferenceEffectiveRead.Subject> subjects = records.stream()
                .map(record -> materialSubject(record))
                .toList();
        Map<ReferenceEffectiveRead.Identity, ReferenceEffectiveRead.ResolvedSubject> resolved =
                referenceRead.resolveBatch(subjects).stream()
                        .collect(Collectors.toMap(
                                ReferenceEffectiveRead.ResolvedSubject::identity, subject -> subject));
        List<Map<String, Object>> effectiveMaterials = new ArrayList<>(records.size());
        for (Map<String, Object> record : records) {
            ReferenceEffectiveRead.ResolvedSubject subject = resolved.get(materialIdentity(record));
            Map<String, Object> result = new LinkedHashMap<>(record);
            result.put("sources", ProviderSourceMetadata.fromJson(
                    stringValue(result.remove("sourceLicenseMetadata"))));
            result.put("effectiveFields", subject.fields());
            result.put("quantity", effectiveValue(subject, "quantity"));
            result.put("verificationStatus", null);
            result.put("provenance", null);
            effectiveMaterials.add(result);
        }
        return List.copyOf(effectiveMaterials);
    }

    @Override
    public java.util.Optional<EffectiveRecipeRead.Recipe> effectiveRecipe(String recipeId) {
        return recipes("").stream()
                .filter(recipe -> recipeId.equals(recipe.get("id")))
                .findFirst()
                .map(recipe -> new EffectiveRecipeRead.Recipe(recipe, recipeMaterials(recipeId)));
    }

    @Override
    public List<Map<String, Object>> effectiveRecipeSummaries() {
        return recipes("");
    }

    @Override
    public List<Map<String, Object>> effectiveRecipeMaterials(String recipeId) {
        return recipeMaterials(recipeId);
    }

    @Override
    @Transactional
    public void publish(CatalogPublication.Batch batch) {
        if (batch.provider() == null || batch.provider().isBlank()
                || batch.sourceObservedAt() == null && !"FOREVERDB".equals(batch.provider())
                || batch.retrievedAt() == null
                || batch.sourceObservedAt() != null
                    && batch.sourceObservedAt().isAfter(batch.retrievedAt())
                || batch.items().isEmpty() && !"FOREVERDB".equals(batch.provider())) {
            throw new InvalidRequestException("CATALOG_BATCH_INVALID",
                    "The catalog batch is incomplete.");
        }
        for (CatalogPublication.Item item : batch.items()) {
            if (item.canonicalId() != null && item.canonicalId() <= 0
                    || item.canonicalId() == null && !"FOREVERDB".equals(batch.provider())
                    || "FOREVERDB".equals(batch.provider())
                        && item.canonicalId() != null
                    || item.providerItemId() == null
                    || item.providerItemId().isBlank() || item.name() == null
                    || item.name().isBlank() || item.vendorSellCopper() != null
                    && item.vendorSellCopper() < 0) {
                throw new InvalidRequestException("CATALOG_ITEM_INVALID",
                        "A catalog item failed validation.");
            }
        }
        if (!batch.items().isEmpty()) {
            repository.publish(batch);
        }
    }

    @Override
    @Transactional
    public int publishRecipes(
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<CatalogPublication.Recipe> recipes,
            Set<String> completedScopes) {
        if (!"FOREVERDB".equals(provider) || retrievedAt == null
                || sourceObservedAt != null && sourceObservedAt.isAfter(retrievedAt)
                || completedScopes == null || completedScopes.isEmpty()) {
            throw new InvalidRequestException("PROFESSION_RECIPE_BATCH_INVALID",
                    "The profession recipe batch is incomplete.");
        }
        return repository.publishRecipes(
                provider, sourceObservedAt, retrievedAt, recipes, completedScopes);
    }

    private Map<Long, CatalogLookup.Item> loadCanonicalItems(Set<Long> ids) {
        Map<Long, CatalogLookup.Item> result = new HashMap<>();
        List<Long> values = List.copyOf(ids);
        for (int start = 0; start < values.size(); start += MAX_RESOLUTION_BATCH_SIZE) {
            Set<Long> batch = Set.copyOf(values.subList(
                    start, Math.min(start + MAX_RESOLUTION_BATCH_SIZE, values.size())));
            result.putAll(catalogLookup.findByCanonicalIds(batch));
        }
        return result;
    }

    private static ReferenceEffectiveRead.Subject recipeSubject(Map<String, Object> record) {
        String provider = stringValue(record.get("sourceProvider"));
        String provenance = stringValue(record.get("provenance"));
        Instant observed = instantValue(record.get("sourceObservedAt"));
        Instant retrieved = instantValue(record.get("retrievedAt"));
        String status = stringValue(record.get("verificationStatus"));
        ReferenceEffectiveRead.SourceValue source = new ReferenceEffectiveRead.SourceValue(
                null, provider, provenance, observed, retrieved, status, "PROVIDER",
                ProviderSourceMetadata.fromJson(stringValue(record.get("sourceLicenseMetadata"))));
        Map<String, List<ReferenceEffectiveRead.SourceValue>> fields = Map.of(
                "name", List.of(withValue(source, record.get("name"))),
                "learnedSkill", List.of(withValue(source, record.get("learnedSkill"))),
                "outputQuantity", List.of(withValue(source, record.get("outputQuantity"))),
                "outputItemId", List.of(withValue(source, record.get("outputItemId"))));
        return new ReferenceEffectiveRead.Subject(recipeIdentity(record), fields);
    }

    private static ReferenceEffectiveRead.Subject materialSubject(Map<String, Object> record) {
        String provider = stringValue(record.get("sourceProvider"));
        String provenance = stringValue(record.get("provenance"));
        Instant observed = instantValue(record.get("sourceObservedAt"));
        Instant retrieved = instantValue(record.get("retrievedAt"));
        ReferenceEffectiveRead.SourceValue source = new ReferenceEffectiveRead.SourceValue(
                record.get("quantity"), provider, provenance, observed, retrieved,
                stringValue(record.get("verificationStatus")), "PROVIDER",
                ProviderSourceMetadata.fromJson(
                        stringValue(record.get("sourceLicenseMetadata"))));
        return new ReferenceEffectiveRead.Subject(
                materialIdentity(record),
                Map.of("quantity", List.of(source)));
    }

    private static ReferenceEffectiveRead.Identity recipeIdentity(Map<String, Object> record) {
        return new ReferenceEffectiveRead.Identity(
                stringValue(record.get("profession")), "recipe", "",
                stringValue(record.get("id")));
    }

    private static ReferenceEffectiveRead.Identity materialIdentity(Map<String, Object> record) {
        return new ReferenceEffectiveRead.Identity(
                stringValue(record.get("profession")), "recipe_material",
                CanonicalReferenceIdentity.recipeMaterialContext(
                        stringValue(record.get("recipeId"))),
                String.valueOf(record.get("itemId")));
    }

    private static ReferenceEffectiveRead.SourceValue withValue(
            ReferenceEffectiveRead.SourceValue source, Object value) {
        return new ReferenceEffectiveRead.SourceValue(
                value, source.provider(), source.provenance(), source.sourceObservedAt(),
                source.retrievedAt(), source.verificationStatus(), source.sourceKind(),
                source.sources());
    }

    private static Object effectiveValue(
            ReferenceEffectiveRead.ResolvedSubject subject, String field) {
        ReferenceEffectiveRead.FieldValue value = subject.fields().get(field);
        return value == null ? null : value.effectiveValue();
    }

    private static Integer numberValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Instant instantValue(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof java.time.OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }
        return null;
    }
}
