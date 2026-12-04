package com.wowcompanion.synchronization.provider.foreverdb;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider;
import com.wowcompanion.shared.domain.ProviderSource;
import com.wowcompanion.shared.domain.SyncCoverage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class ForeverDbProfessionProvider implements SyncProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger(ForeverDbProfessionProvider.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAXIMUM_DETAIL_REQUESTS = 500;
    private static final List<String> PROFESSIONS = List.of("Mining", "Herbalism");

    private final ForeverDbProviderProperties properties;
    private final ForeverDbApiClient client;
    private final ForeverDbRightsPolicy rightsPolicy;
    private final CatalogLookup catalogLookup;
    private final Clock clock;

    public ForeverDbProfessionProvider(
            ForeverDbProviderProperties properties,
            ForeverDbApiClient client,
            ForeverDbRightsPolicy rightsPolicy,
            CatalogLookup catalogLookup,
            Clock clock) {
        this.properties = properties;
        this.client = client;
        this.rightsPolicy = rightsPolicy;
        this.catalogLookup = catalogLookup;
        this.clock = clock;
    }

    @Override
    public String providerId() {
        return "FOREVERDB";
    }

    @Override
    public SyncWorkflow workflow() {
        return SyncWorkflow.PROFESSION_REFERENCE;
    }

    @Override
    public ProviderAvailability availability() {
        return properties.isConfigured()
                ? ProviderAvailability.READY
                : ProviderAvailability.NOT_CONFIGURED;
    }

    @Override
    public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
        List<ProfessionReferencePublication.Entry> references = new ArrayList<>();
        List<CatalogPublication.Recipe> recipes = new ArrayList<>();
        Set<String> relevantItemIds = new TreeSet<>(Comparator.comparingLong(Long::parseLong));
        Set<String> completedScopes = new LinkedHashSet<>();
        Map<String, String> incompleteScopes = new LinkedHashMap<>();
        Map<String, Set<String>> itemDependenciesByScope = new LinkedHashMap<>();
        Map<String, String> detailFailures = new HashMap<>();
        Map<String, Long> exclusionReasons = new LinkedHashMap<>();
        long transportRecords = 0;
        long rightsClearedRecords = 0;
        long excludedRightsRecords = 0;
        long excludedContractRecords = 0;
        int completedEndpoints = 0;
        SyncProviderException firstCapabilityFailure = null;

        for (String profession : PROFESSIONS) {
            String slug = profession.toLowerCase(java.util.Locale.ROOT);
            ProfessionPages professionPages = null;
            try {
                professionPages = fetchProfessionPages(slug, progress);
            } catch (SyncProviderException exception) {
                if (isGlobalStop(exception)) {
                    throw exception;
                }
                incompleteScopes.put(profession + ":training", safeFailureCode(exception));
                incompleteScopes.put(profession + ":recipes", safeFailureCode(exception));
                firstCapabilityFailure = firstCapabilityFailure == null
                        ? exception : firstCapabilityFailure;
            }
            completedEndpoints++;
            if (professionPages != null) {
                logRecordShape(profession, "recipe", professionPages.recipes());
                completedScopes.add(profession + ":training");
                completedScopes.add(profession + ":recipes");
                transportRecords += professionPages.ranks().size()
                        + professionPages.trainers().size()
                        + professionPages.recipes().size();
                for (JsonNode rank : professionPages.ranks()) {
                    ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(rank);
                    if (!assessment.reusable()) {
                        excludedRightsRecords++;
                        continue;
                    }
                    rightsClearedRecords++;
                    ProfessionReferencePublication.Entry normalized =
                            normalizeRank(profession, rank, assessment.sources());
                    if (normalized == null) {
                        excludedContractRecords++;
                        countExclusion(exclusionReasons, "invalid_rank");
                    } else {
                        references.add(normalized);
                    }
                }
                for (JsonNode trainer : professionPages.trainers()) {
                    ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(trainer);
                    if (!assessment.reusable()) {
                        excludedRightsRecords++;
                    } else {
                        rightsClearedRecords++;
                        excludedContractRecords++;
                        countExclusion(exclusionReasons, "unsupported_trainer");
                    }
                }
                for (JsonNode recipe : professionPages.recipes()) {
                    ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(recipe);
                    if (!assessment.reusable()) {
                        excludedRightsRecords++;
                        continue;
                    }
                    rightsClearedRecords++;
                    CatalogPublication.Recipe normalized =
                            normalizeRecipe(profession, recipe, assessment.sources());
                    if (normalized == null) {
                        excludedContractRecords++;
                        countExclusion(exclusionReasons, recipeExclusionReason(recipe));
                        continue;
                    }
                    recipes.add(normalized);
                    relevantItemIds.add(normalized.outputProviderItemId());
                    Set<String> dependencies = itemDependenciesByScope.computeIfAbsent(
                            profession + ":recipes", ignored -> new LinkedHashSet<>());
                    dependencies.add(normalized.outputProviderItemId());
                    normalized.materials().stream()
                            .map(CatalogPublication.RecipeMaterial::providerItemId)
                            .forEach(dependencies::add);
                    normalized.materials().stream()
                            .map(CatalogPublication.RecipeMaterial::providerItemId)
                            .forEach(relevantItemIds::add);
                }
            }

            JsonNode gatheringNodes = null;
            try {
                ForeverDbApiClient.ApiResponse gatheringResponse =
                        client.get("/gathering/" + slug, Map.of());
                gatheringNodes = gatheringResponse.data().get("nodes");
                if (gatheringNodes == null || !gatheringNodes.isArray()) {
                    throw invalid("FOREVERDB_GATHERING_RESPONSE_INVALID");
                }
                completedScopes.add(profession + ":gathering");
            } catch (SyncProviderException exception) {
                if (isGlobalStop(exception)) {
                    throw exception;
                }
                incompleteScopes.put(profession + ":gathering", safeFailureCode(exception));
                firstCapabilityFailure = firstCapabilityFailure == null
                        ? exception : firstCapabilityFailure;
            }
            completedEndpoints++;
            if (gatheringNodes != null) {
                logRecordShape(profession, "gathering", arrayOrEmpty(gatheringNodes));
                transportRecords += gatheringNodes.size();
                Map<String, List<ProfessionReferencePublication.Entry>> gatheringByItem =
                        new LinkedHashMap<>();
                for (JsonNode node : gatheringNodes) {
                    ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(node);
                    if (!assessment.reusable()) {
                        excludedRightsRecords++;
                        continue;
                    }
                    rightsClearedRecords++;
                    ProfessionReferencePublication.Entry normalized =
                            normalizeGathering(profession, node, assessment.sources());
                    if (normalized == null) {
                        excludedContractRecords++;
                        countExclusion(exclusionReasons, gatheringExclusionReason(node));
                    } else {
                        gatheringByItem.computeIfAbsent(
                                normalized.subjectKey(), ignored -> new ArrayList<>()).add(normalized);
                    }
                }
                for (List<ProfessionReferencePublication.Entry> entries : gatheringByItem.values()) {
                    if (entries.stream().distinct().count() > 1) {
                        excludedContractRecords += entries.size();
                        for (int i = 0; i < entries.size(); i++) {
                            countExclusion(exclusionReasons, "gathering_conflicting_item_reference");
                        }
                    } else {
                        ProfessionReferencePublication.Entry entry = entries.getFirst();
                        references.add(entry);
                        relevantItemIds.add(entry.subjectKey());
                        itemDependenciesByScope
                                .computeIfAbsent(
                                        profession + ":gathering",
                                        ignored -> new LinkedHashSet<>())
                                .add(entry.subjectKey());
                        excludedContractRecords += entries.size() - 1;
                        for (int i = 1; i < entries.size(); i++) {
                            countExclusion(exclusionReasons, "gathering_duplicate_equivalent");
                        }
                    }
                }
            }
        }

        LOGGER.info("ForeverDB profession initial contract exclusions: {}", exclusionReasons);
        Map<String, CatalogLookup.Item> existingItems =
                catalogLookup.findByProviderItemIds(providerId(), relevantItemIds);
        Set<String> detailIds = relevantItemIds.stream()
                .filter(id -> {
                    CatalogLookup.Item existing = existingItems.get(id);
                    return existing == null
                            || existing.vendorSellCopper() == null
                                    && existing.vendorSellSourceProvider() == null;
                })
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (detailIds.size() > MAXIMUM_DETAIL_REQUESTS) {
            throw new SyncProviderException(
                    FailureClassification.UNAVAILABLE,
                    "FOREVERDB_DETAIL_REQUEST_BUDGET_EXCEEDED",
                    null);
        }
        Map<String, CatalogPublication.Item> relatedItems = new LinkedHashMap<>();
        for (String itemId : detailIds) {
            ForeverDbApiClient.ApiResponse response = null;
            try {
                response = client.get("/items/" + itemId, Map.of());
            } catch (SyncProviderException exception) {
                if (isGlobalStop(exception)) {
                    throw exception;
                }
                detailFailures.put(itemId, safeFailureCode(exception));
                firstCapabilityFailure = firstCapabilityFailure == null
                        ? exception : firstCapabilityFailure;
            }
            if (response == null) {
                continue;
            }
            transportRecords++;
            ForeverDbRightsPolicy.Assessment assessment = rightsPolicy.assess(response.data());
            if (!assessment.reusable()) {
                excludedRightsRecords++;
                detailFailures.put(itemId, "FOREVERDB_SOURCE_LICENSE_UNRESOLVED");
                continue;
            }
            rightsClearedRecords++;
            CatalogPublication.Item item =
                    ForeverDbCatalogProvider.normalizeItem(response.data(), assessment.sources());
            if (item == null || !item.providerItemId().equals(itemId)) {
                excludedContractRecords++;
                countExclusion(exclusionReasons, "invalid_item_detail");
                detailFailures.put(itemId, "FOREVERDB_ITEM_CONTRACT_INVALID");
                continue;
            }
            relatedItems.put(itemId, item);
        }

        Set<String> mappedItemIds = new HashSet<>(existingItems.keySet());
        mappedItemIds.addAll(relatedItems.keySet());
        for (Map.Entry<String, Set<String>> dependency : itemDependenciesByScope.entrySet()) {
            if (completedScopes.contains(dependency.getKey())) {
                String missingId = dependency.getValue().stream()
                        .filter(itemId -> !mappedItemIds.contains(itemId))
                        .findFirst()
                        .orElse(null);
                if (missingId != null) {
                    incompleteScopes.put(
                            dependency.getKey(),
                            detailFailures.getOrDefault(
                                    missingId, "FOREVERDB_ITEM_MAPPING_UNRESOLVED"));
                    completedScopes.remove(dependency.getKey());
                    firstCapabilityFailure = firstCapabilityFailure == null
                            ? new SyncProviderException(
                                    FailureClassification.INVALID_DATA,
                                    incompleteScopes.get(dependency.getKey()),
                                    null)
                            : firstCapabilityFailure;
                }
            }
        }

        List<CatalogPublication.Recipe> usableRecipes = new ArrayList<>();
        for (CatalogPublication.Recipe recipe : recipes) {
            if (completedScopes.contains(recipe.profession() + ":recipes")) {
                usableRecipes.add(recipe);
            } else {
                excludedContractRecords++;
                countExclusion(exclusionReasons, "incomplete_scope");
            }
        }
        List<ProfessionReferencePublication.Entry> usableReferences = new ArrayList<>();
        for (ProfessionReferencePublication.Entry reference : references) {
            String scopeType = "training".equals(reference.subjectType())
                    ? "training" : "gathering";
            if (completedScopes.contains(reference.profession() + ":" + scopeType)) {
                usableReferences.add(reference);
            } else {
                excludedContractRecords++;
                countExclusion(exclusionReasons, "incomplete_scope");
            }
        }

        LOGGER.info("ForeverDB profession contract exclusions: {}", exclusionReasons);
        if (completedScopes.isEmpty()) {
            if (firstCapabilityFailure != null) {
                throw firstCapabilityFailure;
            }
            throw invalid("FOREVERDB_NO_COMPLETE_REFERENCE_SCOPES");
        }

        long usableRecords = usableRecipes.size() + usableReferences.size() + relatedItems.size();
        SyncCoverage coverage = new SyncCoverage(
                transportRecords,
                rightsClearedRecords,
                usableRecords,
                excludedRightsRecords,
                excludedContractRecords);
        progress.report("NORMALIZING", (long) completedEndpoints, 6L);
        return new NormalizedBatch.ProfessionReferenceBatch(
                providerId(),
                "ForeverDB.net",
                null,
                clock.instant(),
                incompleteScopes.isEmpty(),
                false,
                usableReferences,
                usableRecipes,
                List.copyOf(relatedItems.values()),
                completedScopes,
                incompleteScopes,
                coverage);
    }

    private ProfessionPages fetchProfessionPages(String slug, SyncProgress progress) {
        List<JsonNode> recipes = new ArrayList<>();
        List<JsonNode> ranks = List.of();
        List<JsonNode> trainers = List.of();
        Set<Integer> offsets = new HashSet<>();
        long total = -1;
        int offset = 0;
        int pageNumber = 0;
        while (true) {
            if (!offsets.add(offset) || ++pageNumber > 1000) {
                throw invalid("FOREVERDB_PROFESSION_PAGINATION_INVALID");
            }
            ForeverDbApiClient.ApiResponse response = client.get(
                    "/professions/" + slug,
                    Map.of("limit", Integer.toString(PAGE_SIZE),
                            "offset", Integer.toString(offset)));
            JsonNode data = response.data();
            JsonNode recipePage = data.get("recipes");
            long pageTotal = requiredLong(response.meta(), "total");
            long pageOffset = requiredLong(response.meta(), "offset");
            long pageLimit = requiredLong(response.meta(), "limit");
            if (!data.isObject() || recipePage == null || !recipePage.isArray()
                    || pageOffset != offset || pageLimit < 1 || pageLimit > PAGE_SIZE
                    || recipePage.size() > pageLimit || pageTotal > 100_000
                    || offset + recipePage.size() > pageTotal
                    || total >= 0 && total != pageTotal) {
                throw invalid("FOREVERDB_PROFESSION_PAGINATION_INVALID");
            }
            total = pageTotal;
            if (offset == 0) {
                ranks = arrayOrEmpty(data.get("ranks"));
                trainers = arrayOrEmpty(data.get("trainers"));
            }
            if (offset < total && recipePage.isEmpty()) {
                throw invalid("FOREVERDB_PROFESSION_PAGINATION_INCOMPLETE");
            }
            JsonNode next = response.meta().get("next");
            if ((long) offset + recipePage.size() < total && (next == null || next.isNull())) {
                throw invalid("FOREVERDB_PROFESSION_PAGINATION_INCOMPLETE");
            }
            recipePage.forEach(recipes::add);
            offset += recipePage.size();
            progress.report("FETCHING", (long) offset, total);
            if (offset >= total) {
                break;
            }
        }
        if (recipes.size() != total) {
            throw invalid("FOREVERDB_PROFESSION_PAGINATION_INCOMPLETE");
        }
        return new ProfessionPages(List.copyOf(ranks), List.copyOf(trainers), List.copyOf(recipes));
    }

    private static ProfessionReferencePublication.Entry normalizeRank(
            String profession, JsonNode rank, List<ForeverDbSource> sources) {
        String name = string(rank, "name", "rank");
        String key = string(rank, "id", "key");
        if (key == null) {
            key = name;
        }
        Integer minimumSkill = integer(rank, "minimumSkill", "minSkill", "skillRequired");
        Integer rankCap = integer(rank, "skillCap", "rankCap", "maxSkill");
        if (name == null || key == null
                || minimumSkill != null && minimumSkill < 0
                || rankCap != null && rankCap < 0
                || minimumSkill != null && rankCap != null && rankCap < minimumSkill) {
            return null;
        }
        String subjectKey = safeKey(key);
        if (subjectKey == null) {
            return null;
        }
        return new ProfessionReferencePublication.Entry(
                profession,
                "training",
                subjectKey,
                name,
                minimumSkill,
                rankCap,
                verificationStatus(rank, sources),
                "ForeverDB.net",
                "",
                null,
                providerSources(sources));
    }

    private static CatalogPublication.Recipe normalizeRecipe(
            String profession, JsonNode recipe, List<ForeverDbSource> sources) {
        String recipeId = numericId(recipe.get("id"));
        if (recipeId == null) {
            recipeId = numericId(recipe.get("recipeId"));
        }
        if (recipeId == null) {
            String spellId = numericId(recipe.get("spellId"));
            recipeId = spellId == null ? null : "spell-" + spellId;
        }
        String name = string(recipe, "name");
        JsonNode skill = recipe.get("skill");
        Integer learnedSkill = integer(recipe, "learnedSkill");
        if (learnedSkill == null && recipe.path("learnedFrom").path("sources").isObject()) {
            learnedSkill = integer(recipe.path("learnedFrom").path("sources"), "learnAtSkill");
        }
        Integer orange = integer(skill, "orange");
        Integer yellow = integer(skill, "yellow");
        Integer green = integer(skill, "green");
        Integer grey = integer(skill, "grey", "gray");
        ItemOutput output = normalizeOutput(recipe.get("makes"));
        List<CatalogPublication.RecipeMaterial> materials =
                normalizeMaterials(recipe.get("reagents"));
        List<String> trainingRequirements = trainingRequirements(recipe.get("learnedFrom"));
        JsonNode categoryNode = recipe.get("category");
        String category = categoryNode != null && categoryNode.isString()
                ? categoryNode.stringValue()
                : string(categoryNode, "name");
        String categoryParent = string(categoryNode, "parent");
        if (categoryParent == null && categoryNode != null) {
            categoryParent = string(categoryNode.get("parent"), "name");
        }
        if (recipeId == null || name == null || output == null || materials == null) {
            return null;
        }
        return new CatalogPublication.Recipe(
                recipeId,
                profession,
                name,
                category,
                categoryParent,
                learnedSkill,
                orange,
                yellow,
                green,
                grey,
                output.providerItemId(),
                output.minimum(),
                output.maximum(),
                trainingRequirements,
                sourceClassification(recipe, sources),
                verificationStatus(recipe, sources),
                "ForeverDB.net",
                providerSources(sources),
                materials);
    }

    private static String recipeExclusionReason(JsonNode recipe) {
        if (numericId(recipe.get("id")) == null && numericId(recipe.get("recipeId")) == null
                && numericId(recipe.get("spellId")) == null) {
            return "recipe_missing_identity";
        }
        if (string(recipe, "name") == null) {
            return "recipe_missing_name";
        }
        if (normalizeOutput(recipe.get("makes")) == null) {
            return "recipe_invalid_output";
        }
        return "recipe_invalid_reagents";
    }

    private static String gatheringExclusionReason(JsonNode node) {
        String itemId = numericId(node.get("itemId"));
        JsonNode item = node.get("item");
        if (itemId == null && (item == null || numericId(item.get("id")) == null
                && numericId(item.get("itemId")) == null)) {
            return "gathering_missing_item_identity";
        }
        if (string(node, "itemName", "name") == null && string(item, "name") == null) {
            return "gathering_missing_name";
        }
        return "gathering_invalid_skill";
    }

    private static void countExclusion(Map<String, Long> reasons, String reason) {
        reasons.merge(reason, 1L, Long::sum);
    }

    private static void logRecordShape(String profession, String kind, List<JsonNode> records) {
        Set<String> fields = new TreeSet<>();
        records.stream().limit(10).forEach(record -> collectShape(record, "", fields, 0));
        LOGGER.info("ForeverDB {} {} record fields and types: {}", profession, kind, fields);
    }

    private static void collectShape(JsonNode value, String prefix, Set<String> fields, int depth) {
        if (value == null || !value.isObject() || depth > 1 || fields.size() >= 80) {
            return;
        }
        for (var entry : value.properties()) {
            if (fields.size() >= 80) {
                break;
            }
            String name = entry.getKey();
            if (!name.matches("[A-Za-z][A-Za-z0-9_]{0,39}")) {
                continue;
            }
            JsonNode child = entry.getValue();
            String path = prefix + name;
            fields.add(path + ":" + child.getNodeType());
            if (depth == 0 && Set.of("item", "items", "makes", "reagents", "drops",
                    "loot", "skill", "learnedFrom").contains(name)) {
                if (child.isArray()) {
                    for (int i = 0; i < Math.min(child.size(), 3); i++) {
                        collectShape(child.get(i), path + "[].", fields, depth + 1);
                    }
                } else {
                    collectShape(child, path + ".", fields, depth + 1);
                }
            }
        }
    }

    private static ProfessionReferencePublication.Entry normalizeGathering(
            String profession, JsonNode node, List<ForeverDbSource> sources) {
        String itemId = numericId(node.get("itemId"));
        if (itemId == null) {
            JsonNode item = node.get("item");
            itemId = item == null ? null : numericId(item.get("id"));
            if (itemId == null && item != null) {
                itemId = numericId(item.get("itemId"));
            }
        }
        String name = string(node, "itemName");
        if (name == null && node.get("item") != null) {
            name = string(node.get("item"), "name");
        }
        if (name == null) {
            name = string(node, "name");
        }
        Integer skill = integer(node, "minimumSkill", "skillRequired", "skill");
        if (itemId == null || name == null || skill != null && skill < 0) {
            return null;
        }
        return new ProfessionReferencePublication.Entry(
                profession,
                "gathering",
                itemId,
                name,
                skill,
                null,
                verificationStatus(node, sources),
                "ForeverDB.net",
                "activity:GATHERING",
                "UNKNOWN",
                providerSources(sources));
    }

    private static ItemOutput normalizeOutput(JsonNode makes) {
        if (makes == null || makes.isNull()) {
            return null;
        }
        JsonNode value = makes;
        if (makes.isArray()) {
            if (makes.size() != 1) {
                return null;
            }
            value = makes.get(0);
        }
        String itemId = numericId(value.get("itemId"));
        if (itemId == null) {
            itemId = numericId(value.get("id"));
        }
        Integer count = integer(value, "count", "quantity");
        Integer minimum = integer(value, "min", "minimum");
        Integer maximum = integer(value, "max", "maximum");
        if (count != null) {
            minimum = count;
            maximum = count;
        }
        if (itemId == null || minimum == null || maximum == null
                || minimum < 1 || maximum < minimum) {
            return null;
        }
        return new ItemOutput(itemId, minimum, maximum);
    }

    private static List<CatalogPublication.RecipeMaterial> normalizeMaterials(JsonNode reagents) {
        if (reagents == null || !reagents.isArray()) {
            return null;
        }
        Map<String, CatalogPublication.RecipeMaterial> materials = new LinkedHashMap<>();
        for (JsonNode reagent : reagents) {
            String itemId = numericId(reagent.get("itemId"));
            if (itemId == null) {
                itemId = numericId(reagent.get("id"));
            }
            Integer quantity = integer(reagent, "quantity", "count");
            if (itemId == null || quantity == null || quantity < 1
                    || materials.putIfAbsent(itemId,
                            new CatalogPublication.RecipeMaterial(itemId, quantity)) != null) {
                return null;
            }
        }
        return List.copyOf(materials.values());
    }

    private static List<String> trainingRequirements(JsonNode learnedFrom) {
        if (learnedFrom == null || learnedFrom.isNull()) {
            return List.of();
        }
        Set<String> requirements = new LinkedHashSet<>();
        JsonNode sources = learnedFrom.isObject() ? learnedFrom.get("sources") : null;
        if (sources != null && sources.isObject()) {
            for (String kind : List.of("trainers", "vendors", "quests", "drops")) {
                JsonNode values = sources.get(kind);
                if (values != null && !values.isNull()
                        && (!values.isArray() || !values.isEmpty())) {
                    requirements.add(kind.toUpperCase(java.util.Locale.ROOT));
                }
            }
        }
        if (learnedFrom.isString() && !learnedFrom.stringValue().isBlank()) {
            requirements.add(learnedFrom.stringValue().trim());
        }
        return List.copyOf(requirements);
    }

    private static String sourceClassification(
            JsonNode record, List<ForeverDbSource> sources) {
        return ForeverDbRightsPolicy.sourceClassification(record, sources);
    }

    private static String verificationStatus(JsonNode record, List<ForeverDbSource> sources) {
        return sourceClassification(record, sources);
    }

    private static List<ProviderSource> providerSources(List<ForeverDbSource> sources) {
        return sources.stream()
                .map(source -> new ProviderSource(
                        source.key(), source.licence(), source.label(), source.url()))
                .toList();
    }

    private static List<JsonNode> arrayOrEmpty(JsonNode value) {
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw invalid("FOREVERDB_PROFESSION_RESPONSE_INVALID");
        }
        List<JsonNode> result = new ArrayList<>();
        value.forEach(result::add);
        return List.copyOf(result);
    }

    private static Integer integer(JsonNode object, String... fields) {
        if (object == null || !object.isObject()) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = object.get(field);
            if (value != null && value.isIntegralNumber() && value.canConvertToInt()) {
                return value.intValue();
            }
        }
        return null;
    }

    private static String string(JsonNode object, String... fields) {
        if (object == null || !object.isObject()) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = object.get(field);
            if (value != null && value.isString() && !value.stringValue().isBlank()) {
                return value.stringValue().trim();
            }
        }
        return null;
    }

    private static String numericId(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToLong()
                && value.longValue() > 0
                ? Long.toString(value.longValue())
                : null;
    }

    private static String safeKey(String value) {
        String key = value.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9._-]+", "-");
        return key.matches("[a-z0-9._-]{1,64}") ? key : null;
    }

    private static long requiredLong(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 0) {
            throw invalid("FOREVERDB_PROFESSION_PAGINATION_INVALID");
        }
        return value.longValue();
    }

    private static boolean isGlobalStop(SyncProviderException exception) {
        String code = exception.code();
        return exception.classification() == FailureClassification.UNAUTHORIZED
                || exception.classification() == FailureClassification.RATE_LIMITED
                || exception.classification() == FailureClassification.UNAVAILABLE
                || code != null
                        && (code.contains("SECURITY") || code.contains("TERMS"));
    }

    private static String safeFailureCode(SyncProviderException exception) {
        String code = exception.code();
        return code != null && code.matches("[A-Z0-9_]{1,64}")
                ? code
                : "FOREVERDB_CAPABILITY_FAILED";
    }

    private static SyncProviderException invalid(String code) {
        return new SyncProviderException(FailureClassification.INVALID_DATA, code, null);
    }

    private record ProfessionPages(
            List<JsonNode> ranks, List<JsonNode> trainers, List<JsonNode> recipes) {}

    private record ItemOutput(String providerItemId, int minimum, int maximum) {}
}
