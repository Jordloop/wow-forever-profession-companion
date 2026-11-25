package com.wowcompanion.reference.persistence;

import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;

import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;

public interface ReferenceRepository {
    List<Map<String, Object>> corrections();

    List<Map<String, Object>> professionReference(String profession);

    boolean referenceSubjectExists(ReferenceEffectiveRead.Identity identity);

    List<Map<String, Object>> trainingSources(ReferenceEffectiveRead.Identity identity);

    void lockTrainingIdentity(ReferenceEffectiveRead.Identity identity);

    List<Map<String, Object>> correctionValues(List<ReferenceEffectiveRead.Identity> identities);

    Map<String, Object> saveCorrection(
            ReferenceEffectiveRead.Identity identity,
            String fieldName,
            String correctedValue,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote);

    Map<String, Object> resolveCorrection(
            long id,
            ReferenceEffectiveRead.Identity identity,
            String fieldName,
            String correctedValue,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote);

    void confirmCorrection(long id);

    void removeCorrection(long id);

    List<Map<String, Object>> gatheringAssertions(String profession);

    Map<String, Object> saveGatheringAssertion(
            String profession,
            long canonicalItemId,
            Integer minimumSkill,
            String eligibilityStatus,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote);

    void confirmGatheringAssertion(long id);

    void removeGatheringAssertion(long id);

    void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<ProfessionReferencePublication.Entry> entries);

    void publish(ProfessionReferencePublication.Batch batch);

    void discardStaging(UUID executionId);
}
