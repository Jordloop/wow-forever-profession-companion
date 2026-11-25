package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.wowcompanion.reference.persistence.ReferenceRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void manualCorrectionOverridesProviderWhileRetainingItsValueAndAttribution() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "recipe", "", "SMELT_COPPER");
        Instant observed = Instant.parse("2025-01-01T00:00:00Z");
        ReferenceEffectiveRead.SourceValue provider = new ReferenceEffectiveRead.SourceValue(
                "Smelt Copper", "FOREVERDB", "ForeverDB recipe reference", observed, observed,
                "PROVIDER_VERIFIED", true);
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
                Instant.parse("2025-01-01T00:01:00Z"), "PROVIDER_VERIFIED", true);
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
                200, null, "Manual legacy row", null, null, "UNVERIFIED", false);
        when(repository.correctionValues(List.of(identity))).thenReturn(List.of());

        ReferenceEffectiveRead.FieldValue result = service.resolveBatch(List.of(
                new ReferenceEffectiveRead.Subject(identity, Map.of(
                        "minimumSkill", List.of(candidate))))).getFirst()
                .fields().get("minimumSkill");

        assertEquals(200, result.sourceValue());
        assertNull(result.effectiveValue());
        assertEquals("UNKNOWN", result.precedence());
        assertEquals(true, result.unresolved());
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
    void rejectsCrossedTrainingBoundsWithinTheSameIdentity() {
        ReferenceEffectiveRead.Identity identity =
                new ReferenceEffectiveRead.Identity("Mining", "training", "", "journeyman");
        when(repository.referenceSubjectExists(identity)).thenReturn(true);
        when(repository.trainingBounds(identity)).thenReturn(Map.of(
                "minimumSkill", 50, "rankCap", 150));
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
}
