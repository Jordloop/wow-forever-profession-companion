package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.wowcompanion.reference.persistence.ReferenceRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReferenceServiceTest {
    private final ReferenceRepository repository = mock(ReferenceRepository.class);
    private final ReferenceSubjectLookup subjectLookup = mock(ReferenceSubjectLookup.class);
    private final ReferenceService service = new ReferenceService(repository, subjectLookup);

    @Test
    void canonicalIdentitySerializationIsUnambiguousAcrossComponents() {
        ReferenceEffectiveRead.Identity first =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "", "a:b");
        ReferenceEffectiveRead.Identity second =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "a", "b");

        assertNotEquals(
                CanonicalReferenceIdentity.serialize(first),
                CanonicalReferenceIdentity.serialize(second));
        String context = CanonicalReferenceIdentity.recipeMaterialContext("RECIPE_1");
        assertEquals("RECIPE_1", CanonicalReferenceIdentity.recipeIdFromMaterialContext(context));
        assertNotEquals(
                CanonicalReferenceIdentity.recipeMaterialContext("R"),
                CanonicalReferenceIdentity.recipeMaterialContext("R1"));
    }

    @Test
    void manualCorrectionOverridesProviderWhileRetainingItsValueAndAttribution() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "", "SMELT_COPPER");
        Instant observed = Instant.parse("2025-01-01T00:00:00Z");
        ReferenceEffectiveRead.SourceValue provider = new ReferenceEffectiveRead.SourceValue(
                "Smelt Copper", "FOREVERDB", "ForeverDB recipe reference", observed, observed,
                "PROVIDER_VERIFIED", "PROVIDER");
        ReferenceEffectiveRead.Subject subject = new ReferenceEffectiveRead.Subject(
                identity, Map.of("name", List.of(provider)));
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of(Map.of(
                "id", 7L,
                "profession", "Mining",
                "subjectType", "recipe",
                "contextKey", "",
                "subjectKey", "SMELT_COPPER",
                "fieldName", "name",
                "correctedValue", "Smelt Copper (Manual)",
                "verificationStatus", "UNVERIFIED")));

        ReferenceEffectiveRead.FieldValue result =
                service.resolveBatch(List.of(subject)).getFirst().fields().get("name");

        assertEquals("Smelt Copper", result.sourceValue());
        assertEquals("Smelt Copper (Manual)", result.effectiveValue());
        assertEquals("MANUAL", result.precedence());
        assertEquals("UNVERIFIED", result.verificationStatus());
        assertEquals("FOREVERDB", result.sources().getFirst().provider());
        assertEquals(7L, result.correctionId());
    }

    @Test
    void explicitUnknownCorrectionOverridesKnownEligibilityWithoutBecomingZeroOrVerified() {
        ReferenceEffectiveRead.Identity identity = new ReferenceEffectiveRead.Identity(
                "Herbalism", "gathering", CanonicalReferenceIdentity.gatheringContext(), "3356");
        ReferenceEffectiveRead.SourceValue source = new ReferenceEffectiveRead.SourceValue(
                "ELIGIBLE", "FOREVERDB", "ForeverDB gathering reference",
                Instant.parse("2025-01-01T00:00:00Z"),
                Instant.parse("2025-01-01T00:01:00Z"), "PROVIDER_VERIFIED", "PROVIDER");
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of(Map.of(
                "id", 9L,
                "profession", "Herbalism",
                "subjectType", "gathering",
                "contextKey", CanonicalReferenceIdentity.gatheringContext(),
                "subjectKey", "3356",
                "fieldName", "eligibilityStatus",
                "correctedValue", "UNKNOWN",
                "verificationStatus", "UNVERIFIED")));

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "eligibilityStatus", List.of(source))))).getFirst()
                .fields().get("eligibilityStatus");

        assertEquals("UNKNOWN", result.effectiveValue());
        assertEquals("ELIGIBLE", result.sourceValue());
        assertEquals("MANUAL", result.precedence());
        assertEquals("UNVERIFIED", result.verificationStatus());
    }

    @Test
    void sourceCandidateWithoutApprovedProvenanceIsEvidenceOnly() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "artisan");
        ReferenceEffectiveRead.SourceValue candidate = new ReferenceEffectiveRead.SourceValue(
                200, null, "Manual legacy row", null, null, "UNVERIFIED", "LEGACY");
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of());

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "minimumSkill", List.of(candidate))))).getFirst()
                .fields().get("minimumSkill");

        assertNull(result.sourceValue());
        assertEquals(200, result.sources().getFirst().value());
        assertNull(result.effectiveValue());
        assertEquals("UNKNOWN", result.precedence());
        assertEquals(true, result.unresolved());
    }

    @Test
    void currentProviderObservationWinsConflictingLegacyObservationDeterministically() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "expert");
        ReferenceEffectiveRead.SourceValue legacy = source(
                75, "LEGACY", Instant.parse("2025-01-01T00:00:00Z"));
        ReferenceEffectiveRead.SourceValue current = source(
                150, "PROVIDER", Instant.parse("2025-01-01T00:00:00Z"));
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of());

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "minimumSkill", List.of(legacy, current)))))
                .getFirst().fields().get("minimumSkill");

        assertEquals(150, result.sourceValue());
        assertEquals(150, result.effectiveValue());
        assertEquals("PROVIDER", result.sources().getFirst().sourceKind());
        assertEquals(2, result.sources().size());
    }

    @Test
    void nullCurrentAndLegacyObservationsDoNotHideAKnownEligibleField() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "artisan");
        ReferenceEffectiveRead.SourceValue missingCurrent = source(
                null, "PROVIDER", Instant.parse("2025-01-02T00:00:00Z"));
        ReferenceEffectiveRead.SourceValue knownLegacy = source(
                200, "LEGACY", Instant.parse("2025-01-01T00:00:00Z"));
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of());

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "minimumSkill", List.of(knownLegacy, missingCurrent)))))
                .getFirst().fields().get("minimumSkill");

        assertEquals(200, result.sourceValue());
        assertEquals(200, result.effectiveValue());
        assertEquals(2, result.sources().size());
    }

    @Test
    void manualAssertionFillsUnknownWithoutReplacingTheProviderValue() {
        ReferenceEffectiveRead.Identity identity = new ReferenceEffectiveRead.Identity(
                "Mining", "gathering", CanonicalReferenceIdentity.gatheringContext(), "2770");
        ReferenceEffectiveRead.SourceValue unknown = source(
                "UNKNOWN", "PROVIDER", Instant.parse("2025-01-01T00:00:00Z"));
        ReferenceEffectiveRead.ManualAssertionValue assertion =
                new ReferenceEffectiveRead.ManualAssertionValue(
                        "ELIGIBLE", "USER_CONFIRMED", "IN_GAME_OBSERVATION",
                        null, "Observed", Instant.parse("2025-01-02T00:00:00Z"),
                        "MANUAL_ASSERTION");
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of());

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(
                        identity,
                        Map.of("eligibilityStatus", List.of(unknown)),
                        Map.of("eligibilityStatus", List.of(assertion)))))
                .getFirst().fields().get("eligibilityStatus");

        assertEquals("UNKNOWN", result.sourceValue());
        assertEquals("ELIGIBLE", result.effectiveValue());
        assertEquals("MANUAL_ASSERTION_GAP_FILL", result.precedence());
        assertEquals(1, result.assertions().size());
        assertEquals(1, result.sources().size());
    }

    @Test
    void correctionOverNullProviderValueKeepsSourceObservationsAndAvoidsNullSelectionFailure() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "", "SMELT_COPPER");
        ReferenceEffectiveRead.SourceValue missing = source(
                null, "PROVIDER", Instant.parse("2025-01-01T00:00:00Z"));
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of(Map.of(
                "id", 17L,
                "profession", "Mining",
                "subjectType", "recipe",
                "contextKey", "",
                "subjectKey", "SMELT_COPPER",
                "fieldName", "name",
                "correctedValue", "Corrected name",
                "verificationStatus", "UNVERIFIED")));

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "name", List.of(missing)))))
                .getFirst().fields().get("name");

        assertNull(result.sourceValue());
        assertEquals("Corrected name", result.effectiveValue());
        assertEquals(1, result.sources().size());
        assertEquals(false, result.unresolved());
    }

    @Test
    void batchResolutionUsesAtMostFiveHundredIdentitiesPerQuery() {
        List<ReferenceEffectiveRead.Subject> subjects = new ArrayList<>();
        for (int index = 0; index < 1001; index++) {
            ReferenceEffectiveRead.Identity identity = new ReferenceEffectiveRead.Identity(
                    "Mining", "recipe", "", "RECIPE_" + index);
            subjects.add(new ReferenceEffectiveRead.Subject(identity, Map.of()));
        }
        when(repository.correctionValues(anyList())).thenReturn(List.of());

        assertEquals(1001, service.resolveBatch(subjects).size());

        verify(repository, times(3)).correctionValues(anyList());
    }

    @Test
    void rejectsZeroRecipeMaterialQuantityBeforePersistence() {
        ReferenceService.CorrectionCommand command = new ReferenceService.CorrectionCommand(
                "Mining", "recipe_material", "recipe:8:RECIPE_1", "2770",
                "quantity", "0", null, null, null);

        var exception = assertThrows(
                com.wowcompanion.shared.application.InvalidRequestException.class,
                () -> service.correction(command));

        assertEquals("CORRECTION_VALUE_INVALID", exception.code());
        verify(repository, never()).saveCorrection(any(), any(), any(), any(), any(), any());
    }

    @Test
    void acceptsZeroMinimumSkillAndExplicitUnknownEligibility() {
        ReferenceEffectiveRead.Identity training =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "apprentice");
        when(repository.referenceSubjectExists(training)).thenReturn(true);
        when(repository.trainingSources(training)).thenReturn(List.of());
        when(repository.correctionValues(List.of(training))).thenReturn(List.of());
        service.correction(new ReferenceService.CorrectionCommand(
                "Mining", "training", "", "apprentice", "minimumSkill", "0",
                null, null, null));
        verify(repository).saveCorrection(
                training, "minimumSkill", "0", null, null, null);

        ReferenceEffectiveRead.Identity gathering = new ReferenceEffectiveRead.Identity(
                "Mining", "gathering", CanonicalReferenceIdentity.gatheringContext(), "2770");
        when(subjectLookup.exists(gathering)).thenReturn(true);
        service.correction(new ReferenceService.CorrectionCommand(
                "Mining", "gathering", CanonicalReferenceIdentity.gatheringContext(),
                "2770", "eligibilityStatus", "UNKNOWN", null, null, null));
        verify(repository).saveCorrection(
                gathering, "eligibilityStatus", "UNKNOWN", null, null, null);
    }

    @Test
    void recipeOutputCorrectionRequiresAnExistingCanonicalItem() {
        ReferenceEffectiveRead.Identity recipe =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "", "SMELT_COPPER");
        when(subjectLookup.exists(recipe)).thenReturn(true);
        when(subjectLookup.exists(new ReferenceEffectiveRead.Identity(
                "Mining", "gathering", CanonicalReferenceIdentity.gatheringContext(), "9999")))
                .thenReturn(false);

        var exception = assertThrows(
                com.wowcompanion.shared.application.InvalidRequestException.class,
                () -> service.correction(new ReferenceService.CorrectionCommand(
                        "Mining", "recipe", "", "SMELT_COPPER", "outputItemId", "9999",
                        null, null, null)));

        assertEquals("CORRECTION_ITEM_NOT_FOUND", exception.code());
        verify(repository, never()).saveCorrection(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsCrossedTrainingBoundsWithinTheSameIdentity() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "journeyman");
        when(repository.referenceSubjectExists(identity)).thenReturn(true);
        when(repository.trainingSources(identity)).thenReturn(List.of(Map.of(
                "minimumSkill", 50,
                "rankCap", 150,
                "sourceProvider", "FOREVERDB",
                "provenance", "ForeverDB training reference",
                "sourceObservedAt", java.time.Instant.parse("2025-01-01T00:00:00Z"),
                "retrievedAt", java.time.Instant.parse("2025-01-01T00:01:00Z"),
                "verificationStatus", "UNVERIFIED",
                "sourceKind", "PROVIDER")));
        when(repository.correctionValues(anyList())).thenReturn(List.of());
        ReferenceService.CorrectionCommand command = new ReferenceService.CorrectionCommand(
                "Mining", "training", "", "journeyman", "rankCap", "49",
                null, null, null);

        var exception = assertThrows(
                com.wowcompanion.shared.application.InvalidRequestException.class,
                () -> service.correction(command));

        assertEquals("TRAINING_INTERVAL_INVALID", exception.code());
        verify(repository, never()).saveCorrection(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsExternalEvidenceWithUnsafeSchemeWithoutFetchingIt() {
        ReferenceService.CorrectionCommand command = new ReferenceService.CorrectionCommand(
                "Mining", "training", "", "apprentice", "minimumSkill", "0",
                "EXTERNAL_REFERENCE", "file:///C:/private.txt", null);

        var exception = assertThrows(
                com.wowcompanion.shared.application.InvalidRequestException.class,
                () -> service.correction(command));

        assertEquals("EVIDENCE_URL_INVALID", exception.code());
        verify(repository, never()).saveCorrection(any(), any(), any(), any(), any(), any());
    }

    private static ReferenceEffectiveRead.SourceValue source(
            Object value, String sourceKind, Instant observedAt) {
        return new ReferenceEffectiveRead.SourceValue(
                value, "FOREVERDB", "ForeverDB tested reference",
                observedAt, observedAt.plusSeconds(60), "UNVERIFIED", sourceKind);
    }
}
