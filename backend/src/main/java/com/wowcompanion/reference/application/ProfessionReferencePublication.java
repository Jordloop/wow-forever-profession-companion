package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ProfessionReferencePublication {
    record Entry(
            String profession,
            String subjectType,
            String subjectKey,
            String displayName,
            Integer minimumSkill,
            Integer rankCap,
            String verificationStatus,
            String provenance,
            String contextKey,
            String eligibilityStatus) {
        public Entry(
                String profession,
                String subjectType,
                String subjectKey,
                String displayName,
                Integer minimumSkill,
                Integer rankCap,
                String verificationStatus,
                String provenance) {
            this(profession, subjectType, subjectKey, displayName, minimumSkill, rankCap,
                    verificationStatus, provenance, "", null);
        }
    }

    record Batch(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Entry> entries) {
        public Batch {
            entries = List.copyOf(entries);
        }
    }

    void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Entry> entries);

    void publish(Batch batch);

    void discardStaging(UUID executionId);
}
