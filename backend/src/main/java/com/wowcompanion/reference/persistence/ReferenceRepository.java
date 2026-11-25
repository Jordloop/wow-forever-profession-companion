package com.wowcompanion.reference.persistence;

import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;

import com.wowcompanion.reference.application.ProfessionReferencePublication;

public interface ReferenceRepository {
    List<Map<String, Object>> corrections();

    List<Map<String, Object>> professionReference(String profession);

    void saveCorrection(String subjectType, String subjectKey, String fieldName,
                        String correctedValue, String evidenceNote, String verificationStatus);

    void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<ProfessionReferencePublication.Entry> entries);

    void publish(ProfessionReferencePublication.Batch batch);

    void discardStaging(UUID executionId);
}
