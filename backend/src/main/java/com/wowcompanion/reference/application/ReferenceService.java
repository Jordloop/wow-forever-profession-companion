package com.wowcompanion.reference.application;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.wowcompanion.reference.persistence.ReferenceRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ProviderSourceMetadata;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReferenceService implements ProfessionReferencePublication, ReferenceEffectiveRead {
    private static final int MAX_BATCH_SIZE = 500;
    private static final String UNKNOWN = "UNKNOWN";

    public record CorrectionCommand(
            String profession,
            String subjectType,
            String contextKey,
            String subjectKey,
            String fieldName,
            String correctedValue,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {}

    public record GatheringAssertionCommand(
            String profession,
            Long canonicalItemId,
            Integer minimumSkill,
            String eligibilityStatus,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {}

    private final ReferenceRepository repository;
    private final ReferenceSubjectLookup subjectLookup;

    public ReferenceService(
            ReferenceRepository repository,
            ReferenceSubjectLookup subjectLookup) {
        this.repository = repository;
        this.subjectLookup = subjectLookup;
    }

    private static Map<String, Object> withGatheringItemName(
            Map<String, Object> row, Map<Long, ReferenceSubjectLookup.ItemLabel> itemLabels) {
        long canonicalItemId = ((Number) row.get("canonicalItemId")).longValue();
        ReferenceSubjectLookup.ItemLabel item = itemLabels.get(canonicalItemId);
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.put("subjectKey", Long.toString(canonicalItemId));
        result.put("displayName", item == null ? null : item.name());
        result.put("itemSourceProvider", item == null ? null : item.sourceProvider());
        return result;
    }

    public List<Map<String, Object>> corrections() {
        return repository.corrections();
    }

    public List<Map<String, Object>> gatheringAssertions(String profession) {
        String selectedProfession = profession == null || profession.isBlank()
                ? "" : CanonicalReferenceIdentity.requireProfession(profession);
        List<Map<String, Object>> rows = repository.gatheringAssertions(selectedProfession);
        Set<Long> canonicalIds = rows.stream()
                .map(row -> ((Number) row.get("canonicalItemId")).longValue())
                .collect(java.util.stream.Collectors.toSet());
        Map<Long, ReferenceSubjectLookup.ItemLabel> itemLabels = subjectLookup.itemLabels(canonicalIds);
        return rows.stream().map(row -> withGatheringItemName(row, itemLabels)).toList();
    }

    @Override
    public List<Map<String, Object>> professionReference(String profession) {
        String selectedProfession = profession == null || profession.isBlank()
                ? "" : CanonicalReferenceIdentity.requireProfession(profession);
        Map<Identity, Map<String, List<SourceValue>>> sourceFields = new LinkedHashMap<>();
        Map<Identity, Map<String, List<ManualAssertionValue>>> assertionFields =
                new LinkedHashMap<>();
        Map<Identity, String> displayNames = new HashMap<>();
        Map<Identity, String> displayNameProviders = new HashMap<>();
        Set<Identity> catalogDisplayNames = new HashSet<>();
        for (Map<String, Object> row : repository.professionReference(selectedProfession)) {
            Identity identity = identity(row);
            Map<String, List<SourceValue>> fields =
                    sourceFields.computeIfAbsent(identity, ignored -> new LinkedHashMap<>());
            SourceValue source = sourceValue(row);
            addSource(fields, "displayName", row.get("displayName"), source);
            addSource(fields, "minimumSkill", row.get("minimumSkill"), source);
            addSource(fields, "rankCap", row.get("rankCap"), source);
            if ("gathering".equals(identity.subjectType())) {
                addSource(fields, "eligibilityStatus", row.get("eligibilityStatus"), source);
            }
            displayNames.merge(identity, String.valueOf(row.get("displayName")),
                    (left, right) -> preferCurrentProviderName(left, right, row));
        }
        for (Map<String, Object> assertion : gatheringAssertions(selectedProfession)) {
            Identity identity = new Identity(
                    string(assertion.get("profession")),
                    "gathering",
                    CanonicalReferenceIdentity.gatheringContext(),
                    string(assertion.get("subjectKey")));
            Map<String, List<SourceValue>> fields =
                    sourceFields.computeIfAbsent(identity, ignored -> new LinkedHashMap<>());
            Map<String, List<ManualAssertionValue>> assertions =
                    assertionFields.computeIfAbsent(identity, ignored -> new LinkedHashMap<>());
            ManualAssertionValue assertionValue = new ManualAssertionValue(
                    assertion.get("minimumSkill"),
                    string(assertion.get("verificationStatus")),
                    nullableString(assertion.get("evidenceKind")),
                    nullableString(assertion.get("evidenceUrl")),
                    nullableString(assertion.get("evidenceNote")),
                    instant(assertion.get("confirmedAt")),
                    nullableString(assertion.get("provenance")));
            assertions.computeIfAbsent("minimumSkill", ignored -> new ArrayList<>())
                    .add(assertionValue);
            assertions.computeIfAbsent("eligibilityStatus", ignored -> new ArrayList<>())
                    .add(new ManualAssertionValue(
                            assertion.get("eligibilityStatus"),
                            assertionValue.verificationStatus(),
                            assertionValue.evidenceKind(),
                            assertionValue.evidenceUrl(),
                            assertionValue.evidenceNote(),
                            assertionValue.confirmedAt(),
                            assertionValue.provenance()));
            displayNames.put(identity, string(assertion.get("displayName")));
            displayNameProviders.put(identity, nullableString(assertion.get("itemSourceProvider")));
            catalogDisplayNames.add(identity);
        }

        Set<Identity> identities = new LinkedHashSet<>(sourceFields.keySet());
        identities.addAll(assertionFields.keySet());
        List<Subject> subjects = identities.stream()
                .map(identity -> new Subject(identity,
                        sourceFields.getOrDefault(identity, Map.of()),
                        assertionFields.getOrDefault(identity, Map.of())))
                .toList();
        Map<Identity, ResolvedSubject> resolvedByIdentity = resolveBatch(subjects).stream()
                .collect(Collectors.toMap(ResolvedSubject::identity, subject -> subject));
        return resolvedByIdentity.entrySet().stream()
                .map(entry -> referenceRow(entry.getKey(), entry.getValue(),
                        displayNames.get(entry.getKey()), displayNameProviders.get(entry.getKey()),
                        catalogDisplayNames.contains(entry.getKey())))
                .sorted(Comparator
                        .comparing((Map<String, Object> row) ->
                                (String) row.get("profession"))
                        .thenComparing(row -> row.get("minimumSkill") instanceof Number number
                                ? number.intValue() : Integer.MIN_VALUE)
                        .thenComparing(row -> String.valueOf(row.get("displayName"))))
                .toList();
    }

    @Override
    public List<ResolvedSubject> resolveBatch(List<Subject> subjects) {
        List<ResolvedSubject> resolved = new ArrayList<>(subjects.size());
        for (int start = 0; start < subjects.size(); start += MAX_BATCH_SIZE) {
            List<Subject> batch = subjects.subList(
                    start, Math.min(start + MAX_BATCH_SIZE, subjects.size()));
            List<Map<String, Object>> correctionRows = repository.correctionValues(
                    batch.stream().map(subject -> subject.identity()).toList());
            Map<Identity, Map<String, Map<String, Object>>> corrections = new HashMap<>();
            for (Map<String, Object> correction : correctionRows) {
                Identity identity = identity(correction);
                corrections.computeIfAbsent(identity, ignored -> new HashMap<>())
                        .put(string(correction.get("fieldName")), correction);
            }
            for (Subject subject : batch) {
                resolved.add(resolveSubject(subject,
                        corrections.getOrDefault(subject.identity(), Map.of())));
            }
        }
        return List.copyOf(resolved);
    }

    @Transactional
    public Map<String, Object> correction(CorrectionCommand command) {
        Identity identity = identity(command);
        String value = validateCorrectedValue(identity, command.fieldName(), command.correctedValue());
        Evidence evidence = validateEvidence(
                command.evidenceKind(), command.evidenceUrl(), command.evidenceNote());
        validateSubject(identity);
        validateTrainingInterval(identity, command.fieldName(), value);
        return repository.saveCorrection(identity, command.fieldName(), value,
                evidence.kind(), evidence.url(), evidence.note());
    }

    @Transactional
    public Map<String, Object> updateCorrection(long id, CorrectionCommand command) {
        Map<String, Object> current = correctionById(id);
        Identity identity = identity(current);
        if (command.profession() != null && !command.profession().equals(identity.profession())
                || command.subjectType() != null && !command.subjectType().equals(identity.subjectType())
                || command.subjectKey() != null && !command.subjectKey().equals(identity.subjectKey())
                || command.contextKey() != null && !command.contextKey().equals(identity.contextKey())
                || command.fieldName() != null
                    && !command.fieldName().equals(current.get("fieldName"))) {
            throw invalid("CORRECTION_IDENTITY_IMMUTABLE",
                    "Changing a correction identity requires resolving it as a review item.");
        }
        String fieldName = command.fieldName() == null
                ? string(current.get("fieldName")) : command.fieldName();
        String value = validateCorrectedValue(identity, fieldName, command.correctedValue());
        Evidence evidence = validateEvidence(
                command.evidenceKind(), command.evidenceUrl(), command.evidenceNote());
        validateSubject(identity);
        validateTrainingInterval(identity, fieldName, value);
        return repository.saveCorrection(identity, fieldName, value,
                evidence.kind(), evidence.url(), evidence.note());
    }

    @Transactional
    public Map<String, Object> resolveCorrection(long id, CorrectionCommand command) {
        Map<String, Object> current = correctionById(id);
        String fieldName = command.fieldName() == null
                ? string(current.get("fieldName")) : command.fieldName();
        Identity identity = identity(command);
        String value = validateCorrectedValue(identity, fieldName, command.correctedValue());
        Evidence evidence = validateEvidence(
                command.evidenceKind(), command.evidenceUrl(), command.evidenceNote());
        validateSubject(identity);
        validateTrainingInterval(identity, fieldName, value);
        return repository.resolveCorrection(id, identity, fieldName, value,
                evidence.kind(), evidence.url(), evidence.note());
    }

    @Transactional
    public void confirmCorrection(long id) {
        repository.confirmCorrection(id);
    }

    @Transactional
    public void removeCorrection(long id) {
        repository.removeCorrection(id);
    }

    @Transactional
    public Map<String, Object> gatheringAssertion(GatheringAssertionCommand command) {
        String profession = CanonicalReferenceIdentity.requireProfession(command.profession());
        if (command.canonicalItemId() == null || command.canonicalItemId() <= 0
                || command.minimumSkill() != null && command.minimumSkill() < 0) {
            throw invalid("GATHERING_ASSERTION_INVALID",
                    "The gathering assertion fields are invalid.");
        }
        String eligibility = command.eligibilityStatus() == null
                ? UNKNOWN : command.eligibilityStatus();
        if (!Set.of("ELIGIBLE", "INELIGIBLE", UNKNOWN).contains(eligibility)) {
            throw invalid("GATHERING_ELIGIBILITY_INVALID",
                    "Gathering reference eligibility must be ELIGIBLE, INELIGIBLE, or UNKNOWN.");
        }
        Evidence evidence = validateEvidence(
                command.evidenceKind(), command.evidenceUrl(), command.evidenceNote());
        Identity identity = new Identity(profession, "gathering",
                CanonicalReferenceIdentity.gatheringContext(),
                command.canonicalItemId().toString());
        if (!subjectLookup.exists(identity)) {
            throw invalid("CANONICAL_ITEM_NOT_FOUND",
                    "Gathering assertions require an existing canonical catalog item.");
        }
        Map<String, Object> saved = repository.saveGatheringAssertion(
                profession, command.canonicalItemId(), command.minimumSkill(), eligibility,
                evidence.kind(), evidence.url(), evidence.note());
        return withGatheringItemName(
                saved, subjectLookup.itemLabels(Set.of(command.canonicalItemId())));
    }

    @Transactional
    public void confirmGatheringAssertion(long id) {
        repository.confirmGatheringAssertion(id);
    }

    @Transactional
    public void removeGatheringAssertion(long id) {
        repository.removeGatheringAssertion(id);
    }

    @Override
    @Transactional
    public void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<ProfessionReferencePublication.Entry> entries) {
        validateBatchMetadata(executionId, provider, sourceObservedAt, retrievedAt);
        if (entries.isEmpty() || entries.size() > MAX_BATCH_SIZE) {
            throw invalid("REFERENCE_STAGE_BATCH_INVALID",
                    "The profession reference stage batch is invalid.");
        }
        validateEntries(entries);
        repository.stage(executionId, provider, sourceObservedAt, retrievedAt, entries);
    }

    @Override
    @Transactional
    public int publish(ProfessionReferencePublication.Batch batch) {
        validateBatchMetadata(
                batch.executionId(), batch.provider(), batch.sourceObservedAt(), batch.retrievedAt());
        if (batch.entries().isEmpty()
                && (!"FOREVERDB".equals(batch.provider()) || batch.completedScopes().isEmpty())) {
            throw invalid("REFERENCE_BATCH_INVALID",
                    "The profession reference batch is incomplete.");
        }
        validateEntries(batch.entries());
        return repository.publish(batch);
    }

    @Override
    @Transactional
    public void discardStaging(UUID executionId) {
        repository.discardStaging(executionId);
    }

    private ResolvedSubject resolveSubject(
            Subject subject, Map<String, Map<String, Object>> corrections) {
        Set<String> fields = new LinkedHashSet<>(subject.fields().keySet());
        fields.addAll(subject.assertions().keySet());
        fields.addAll(corrections.keySet());
        Map<String, FieldValue> resolutions = new LinkedHashMap<>();
        for (String fieldName : fields) {
            List<SourceValue> sources = ReferenceSourcePolicy.orderObservations(
                    subject.fields().getOrDefault(fieldName, List.of()));
            List<ManualAssertionValue> assertions =
                    subject.assertions().getOrDefault(fieldName, List.of());
            SourceValue primary = ReferenceSourcePolicy.primarySource(sources).orElse(null);
            ManualAssertionValue manualAssertion = assertions.stream()
                    .filter(assertion -> assertion.value() != null)
                    .findFirst().orElse(null);
            Map<String, Object> correction = corrections.get(fieldName);
            Object effectiveValue;
            String precedence;
            String verificationStatus;
            Long correctionId = null;
            String evidenceKind = null;
            String evidenceUrl = null;
            String evidenceNote = null;

            if (correction != null) {
                effectiveValue = correctedFieldValue(fieldName,
                        string(correction.get("correctedValue")));
                precedence = "MANUAL";
                verificationStatus = string(correction.get("verificationStatus"));
                correctionId = ((Number) correction.get("id")).longValue();
                evidenceKind = nullableString(correction.get("evidenceKind"));
                evidenceUrl = nullableString(correction.get("evidenceUrl"));
                evidenceNote = nullableString(correction.get("evidenceNote"));
            } else if (primary != null && !isUnknown(primary.value())) {
                effectiveValue = primary.value();
                precedence = "PRIMARY_SOURCE";
                verificationStatus = primary.verificationStatus();
            } else if (manualAssertion != null) {
                effectiveValue = manualAssertion.value();
                precedence = "MANUAL_ASSERTION_GAP_FILL";
                verificationStatus = manualAssertion.verificationStatus();
            } else if (primary != null) {
                effectiveValue = primary.value();
                precedence = "PRIMARY_SOURCE";
                verificationStatus = primary.verificationStatus();
            } else {
                effectiveValue = null;
                precedence = "UNKNOWN";
                verificationStatus = "UNVERIFIED";
            }
            boolean unresolved = correction == null && primary == null
                    && manualAssertion == null
                    && !sources.isEmpty();
            resolutions.put(fieldName, new FieldValue(
                    primary == null ? null : primary.value(),
                    sources,
                    assertions,
                    effectiveValue,
                    precedence,
                    verificationStatus,
                    primary == null ? null : primary.provider(),
                    primary == null ? null : primary.provenance(),
                    primary == null ? null : primary.sourceObservedAt(),
                    primary == null ? null : primary.retrievedAt(),
                    correctionId, evidenceKind, evidenceUrl, evidenceNote, unresolved));
        }
        return new ResolvedSubject(subject.identity(), resolutions);
    }

    private Map<String, Object> referenceRow(
            Identity identity, ResolvedSubject resolved, String sourceDisplayName,
            String itemSourceProvider, boolean sourceDisplayNameFromCatalog) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("profession", identity.profession());
        row.put("subjectType", identity.subjectType());
        row.put("contextKey", identity.contextKey());
        row.put("subjectKey", identity.subjectKey());
        row.put("sourceDisplayName", sourceDisplayName);
        row.put("itemSourceProvider", itemSourceProvider);
        row.put("sourceDisplayNameFromCatalog", sourceDisplayNameFromCatalog);
        row.put("displayName", effective(resolved, "displayName"));
        row.put("minimumSkill", effective(resolved, "minimumSkill"));
        row.put("rankCap", effective(resolved, "rankCap"));
        row.put("eligibilityStatus", effective(resolved, "eligibilityStatus") == null
                ? UNKNOWN : effective(resolved, "eligibilityStatus"));
        row.put("verificationStatus", null);
        row.put("provenance", null);
        row.put("fields", resolved.fields());
        return row;
    }

    private static Object effective(ResolvedSubject subject, String fieldName) {
        FieldValue field = subject.fields().get(fieldName);
        return field == null ? null : field.effectiveValue();
    }

    private static void addSource(
            Map<String, List<SourceValue>> fields,
            String fieldName,
            Object value,
            SourceValue source) {
        fields.computeIfAbsent(fieldName, ignored -> new ArrayList<>())
                .add(new SourceValue(value, source.provider(), source.provenance(),
                        source.sourceObservedAt(), source.retrievedAt(),
                        source.verificationStatus(), source.sourceKind(), source.sources()));
    }

    private static SourceValue sourceValue(Map<String, Object> row) {
        String provider = nullableString(row.get("sourceProvider"));
        String provenance = nullableString(row.get("provenance"));
        Instant observedAt = instant(row.get("sourceObservedAt"));
        Instant retrievedAt = instant(row.get("retrievedAt"));
        return new SourceValue(null, provider, provenance, observedAt, retrievedAt,
                nullableString(row.get("verificationStatus")),
                nullableString(row.get("sourceKind")),
                ProviderSourceMetadata.fromJson(
                        nullableString(row.get("sourceLicenseMetadata"))));
    }

    private static String preferCurrentProviderName(
            String left, String right, Map<String, Object> row) {
        if ("PROVIDER".equals(row.get("sourceKind")) && "FOREVERDB".equals(row.get("sourceProvider"))) {
            return right;
        }
        return left;
    }

    private void validateSubject(Identity identity) {
        boolean exists = switch (identity.subjectType()) {
            case "training" -> repository.referenceSubjectExists(identity);
            case "gathering" -> subjectLookup.exists(identity);
            case "recipe", "recipe_material" -> subjectLookup.exists(identity);
            default -> false;
        };
        if (!exists) {
            throw invalid("REFERENCE_SUBJECT_NOT_FOUND",
                    "The reference subject does not exist in the canonical source data.");
        }
    }

    private String validateCorrectedValue(Identity identity, String fieldName, String value) {
        if (fieldName == null || value == null || value.isBlank()) {
            throw invalid("CORRECTION_VALUE_REQUIRED",
                    "A non-blank correction value is required.");
        }
        Set<String> supported = switch (identity.subjectType()) {
            case "training" -> Set.of("displayName", "minimumSkill", "rankCap");
            case "recipe" -> Set.of("name", "learnedSkill", "outputQuantity", "outputItemId");
            case "recipe_material" -> Set.of("quantity");
            case "gathering" -> Set.of("minimumSkill", "eligibilityStatus");
            default -> Set.of();
        };
        if (!supported.contains(fieldName)) {
            throw invalid("CORRECTION_FIELD_UNSUPPORTED",
                    "The field is not supported for this reference subject.");
        }
        if (Set.of("displayName", "name").contains(fieldName)) {
            String normalized = value.trim();
            if (normalized.isEmpty() || normalized.length() > 160) {
                throw invalid("CORRECTION_VALUE_INVALID",
                        "The text correction exceeds the supported length.");
            }
            return normalized;
        }
        if ("eligibilityStatus".equals(fieldName)) {
            if (!Set.of("ELIGIBLE", "INELIGIBLE", UNKNOWN).contains(value)) {
                throw invalid("CORRECTION_VALUE_INVALID",
                        "Reference eligibility must be ELIGIBLE, INELIGIBLE, or UNKNOWN.");
            }
            return value;
        }
        long numeric;
        if (!value.matches("[0-9]+")) {
            throw invalid("CORRECTION_VALUE_INVALID",
                    "The numeric correction must be a non-negative integer.");
        }
        try {
            numeric = Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw invalid("CORRECTION_VALUE_INVALID",
                    "The numeric correction is outside the supported range.");
        }
        if ("outputItemId".equals(fieldName)) {
            if (numeric <= 0 || !subjectLookup.exists(new Identity(
                    identity.profession(), "gathering",
                    CanonicalReferenceIdentity.gatheringContext(), Long.toString(numeric)))) {
                throw invalid("CORRECTION_ITEM_NOT_FOUND",
                        "The recipe output must reference an existing canonical item.");
            }
            return Long.toString(numeric);
        }
        if (numeric > Integer.MAX_VALUE
                || ("outputQuantity".equals(fieldName) || "quantity".equals(fieldName))
                    && numeric == 0) {
            throw invalid("CORRECTION_VALUE_INVALID",
                    "The numeric correction is outside the supported range.");
        }
        return Long.toString(numeric);
    }

    private void validateTrainingInterval(Identity identity, String fieldName, String value) {
        if (!"training".equals(identity.subjectType())
                || !Set.of("minimumSkill", "rankCap").contains(fieldName)) {
            return;
        }
        repository.lockTrainingIdentity(identity);
        Map<String, List<SourceValue>> fields = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.trainingSources(identity)) {
            SourceValue source = sourceValue(row);
            addSource(fields, "minimumSkill", row.get("minimumSkill"), source);
            addSource(fields, "rankCap", row.get("rankCap"), source);
        }
        Map<String, Map<String, Object>> corrections = new HashMap<>();
        for (Map<String, Object> correction : repository.correctionValues(List.of(identity))) {
            corrections.put(string(correction.get("fieldName")), correction);
        }
        corrections.put(fieldName, Map.of(
                "id", -1L,
                "correctedValue", value,
                "verificationStatus", "UNVERIFIED"));
        ResolvedSubject resolved = resolveSubject(new Subject(identity, fields), corrections);
        Integer minimum = integer(effective(resolved, "minimumSkill"));
        Integer cap = integer(effective(resolved, "rankCap"));
        if (minimum != null && cap != null && cap < minimum) {
            throw invalid("TRAINING_INTERVAL_INVALID",
                    "Rank cap must be at least the minimum skill for the same training interval.");
        }
    }

    private static Evidence validateEvidence(
            String kind, String url, String note) {
        String normalizedUrl = url == null || url.isBlank() ? null : url.trim();
        String normalizedNote = note == null || note.isBlank() ? null : note.trim();
        if (normalizedNote != null && normalizedNote.length() > 500) {
            throw invalid("EVIDENCE_INVALID", "Evidence notes may contain at most 500 characters.");
        }
        if (normalizedUrl != null) {
            if (normalizedUrl.length() > 2048) {
                throw invalid("EVIDENCE_URL_INVALID", "The evidence URL is too long.");
            }
            try {
                URI uri = URI.create(normalizedUrl);
                String scheme = uri.getScheme();
                if (scheme == null
                        || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                        || uri.getHost() == null || uri.getUserInfo() != null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
                throw invalid("EVIDENCE_URL_INVALID",
                        "Evidence URLs must use a safe HTTP or HTTPS address.");
            }
        }
        String normalizedKind = kind == null || kind.isBlank() ? null : kind.trim();
        if (normalizedKind == null) {
            if (normalizedUrl != null) {
                normalizedKind = "EXTERNAL_REFERENCE";
            } else if (normalizedNote != null) {
                normalizedKind = "MANUAL_NOTE";
            }
        }
        if (normalizedKind != null) {
            if (!Set.of("IN_GAME_OBSERVATION", "EXTERNAL_REFERENCE", "MANUAL_NOTE")
                    .contains(normalizedKind)
                    || "EXTERNAL_REFERENCE".equals(normalizedKind) && normalizedUrl == null
                    || !"EXTERNAL_REFERENCE".equals(normalizedKind) && normalizedUrl != null
                    || "IN_GAME_OBSERVATION".equals(normalizedKind) && normalizedNote == null
                    || "MANUAL_NOTE".equals(normalizedKind) && normalizedNote == null) {
                throw invalid("EVIDENCE_INVALID",
                        "Evidence kind and its note or URL do not match.");
            }
        }
        return new Evidence(normalizedKind, normalizedUrl, normalizedNote);
    }

    private Identity identity(CorrectionCommand command) {
        String type = command.subjectType();
        String key = command.subjectKey();
        String profession = command.profession() == null || command.profession().isBlank()
                ? inferProfession(type, key)
                : CanonicalReferenceIdentity.requireProfession(command.profession());
        String context = command.contextKey() == null ? "" : command.contextKey();
        if (key == null || key.isBlank()) {
            throw invalid("REFERENCE_IDENTITY_INVALID", "A canonical subject key is required.");
        }
        switch (type == null ? "" : type) {
            case "training", "recipe" -> {
                if (!context.isEmpty()) {
                    throw invalid("REFERENCE_IDENTITY_INVALID",
                            "This reference subject does not accept a context key.");
                }
            }
            case "gathering" -> {
                if (!CanonicalReferenceIdentity.gatheringContext().equals(context)
                        || canonicalItemKey(key) == null) {
                    throw invalid("REFERENCE_IDENTITY_INVALID",
                            "Gathering corrections require a canonical item and GATHERING activity.");
                }
            }
            case "recipe_material" -> {
                CanonicalReferenceIdentity.recipeIdFromMaterialContext(context);
                if (canonicalItemKey(key) == null) {
                    throw invalid("REFERENCE_IDENTITY_INVALID",
                            "Recipe material corrections require a canonical item key.");
                }
            }
            default -> throw invalid("REFERENCE_IDENTITY_INVALID",
                    "The reference subject type is not supported.");
        }
        return new Identity(profession, type, context, key);
    }

    private String inferProfession(String subjectType, String subjectKey) {
        if ("training".equals(subjectType) && subjectKey != null) {
            List<String> matches = repository.professionReference("").stream()
                    .filter(row -> "training".equals(row.get("subjectType"))
                            && subjectKey.equals(row.get("subjectKey")))
                    .map(row -> string(row.get("profession")))
                    .distinct()
                    .toList();
            if (matches.size() == 1) {
                return CanonicalReferenceIdentity.requireProfession(matches.getFirst());
            }
        } else if ("recipe".equals(subjectType) && subjectKey != null) {
            String profession = subjectLookup.professionForRecipe(subjectKey);
            if (profession != null) {
                return CanonicalReferenceIdentity.requireProfession(profession);
            }
        }
        throw invalid("REFERENCE_PROFESSION_REQUIRED",
                "A profession is required when the subject identity is ambiguous or incomplete.");
    }

    private Identity identity(Map<String, Object> row) {
        return new Identity(
                nullableString(row.get("profession")),
                string(row.get("subjectType")),
                row.get("contextKey") == null ? "" : string(row.get("contextKey")),
                string(row.get("subjectKey")));
    }

    private Map<String, Object> correctionById(long id) {
        return repository.corrections().stream()
                .filter(correction -> ((Number) correction.get("id")).longValue() == id)
                .findFirst()
                .orElseThrow(() -> invalid("CORRECTION_NOT_FOUND", "The correction was not found."));
    }

    private static Long canonicalItemKey(String key) {
        try {
            long value = Long.parseLong(key);
            return value > 0 ? value : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Object correctedFieldValue(String fieldName, String value) {
        if (Set.of("displayName", "name", "eligibilityStatus").contains(fieldName)) {
            return value;
        }
        long number = Long.parseLong(value);
        return "outputItemId".equals(fieldName) ? number : (int) number;
    }

    private static boolean isUnknown(Object value) {
        return value == null || UNKNOWN.equalsIgnoreCase(String.valueOf(value));
    }

    private static Instant instant(Object value) {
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

    private static Integer integer(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static String nullableString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static void validateBatchMetadata(
            UUID executionId, String provider, Instant sourceObservedAt, Instant retrievedAt) {
        if (executionId == null || provider == null || provider.isBlank()
                || sourceObservedAt == null && !"FOREVERDB".equals(provider)
                || retrievedAt == null
                || sourceObservedAt != null && sourceObservedAt.isAfter(retrievedAt)) {
            throw invalid("REFERENCE_BATCH_INVALID",
                    "The profession reference batch metadata is incomplete.");
        }
    }

    private static void validateEntries(List<ProfessionReferencePublication.Entry> entries) {
        Set<Identity> identities = new HashSet<>();
        for (ProfessionReferencePublication.Entry entry : entries) {
            String context = entry.contextKey() == null ? "" : entry.contextKey();
            String profession = CanonicalReferenceIdentity.requireProfession(entry.profession());
            if (entry.subjectType() == null || entry.subjectKey() == null
                    || entry.displayName() == null || entry.displayName().isBlank()
                    || entry.subjectKey().isBlank() || entry.verificationStatus() == null
                    || entry.verificationStatus().isBlank() || entry.provenance() == null
                    || entry.provenance().isBlank()
                    || entry.minimumSkill() != null && entry.minimumSkill() < 0
                    || entry.rankCap() != null && entry.rankCap() < 0
                    || "training".equals(entry.subjectType())
                        && entry.minimumSkill() != null && entry.rankCap() != null
                        && entry.rankCap() < entry.minimumSkill()) {
                throw invalid("REFERENCE_ENTRY_INVALID",
                        "A profession reference entry failed validation.");
            }
            if ("gathering".equals(entry.subjectType())) {
                if (!CanonicalReferenceIdentity.gatheringContext().equals(context)
                        || canonicalItemKey(entry.subjectKey()) == null
                        || entry.eligibilityStatus() == null
                        || !Set.of("ELIGIBLE", "INELIGIBLE", UNKNOWN)
                                    .contains(entry.eligibilityStatus())) {
                    throw invalid("REFERENCE_ENTRY_INVALID",
                            "Gathering entries require a canonical item, supported activity, and eligibility status.");
                }
            } else if (!"training".equals(entry.subjectType()) || !context.isEmpty()
                    || entry.eligibilityStatus() != null) {
                throw invalid("REFERENCE_ENTRY_INVALID",
                        "Only training and approved generic gathering reference entries are supported.");
            }
            Identity identity = new Identity(
                    profession, entry.subjectType(), context, entry.subjectKey());
            if (!identities.add(identity)) {
                throw invalid("REFERENCE_ENTRY_DUPLICATE",
                        "A profession reference batch cannot contain duplicate identities.");
            }
        }
    }

    private static InvalidRequestException invalid(String code, String message) {
        return new InvalidRequestException(code, message);
    }

    private record Evidence(String kind, String url, String note) {}
}
