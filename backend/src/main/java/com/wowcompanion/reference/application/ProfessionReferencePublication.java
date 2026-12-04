package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Set;

import com.wowcompanion.shared.domain.ProviderSource;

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
            String eligibilityStatus,
            List<ProviderSource> sources) {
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
                    verificationStatus, provenance, "", null, List.of());
        }

        public Entry(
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
            this(profession, subjectType, subjectKey, displayName, minimumSkill, rankCap,
                    verificationStatus, provenance, contextKey, eligibilityStatus, List.of());
        }

        public Entry {
            sources = List.copyOf(sources);
        }
    }

    record Batch(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Entry> entries,
            Set<String> completedScopes) {
        public Batch(
                UUID executionId,
                String provider,
                Instant sourceObservedAt,
                Instant retrievedAt,
                List<Entry> entries) {
            this(executionId, provider, sourceObservedAt, retrievedAt, entries, Set.of());
        }

        public Batch {
            entries = List.copyOf(entries);
            completedScopes = Set.copyOf(completedScopes);
        }
    }

    void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<Entry> entries);

    int publish(Batch batch);

    void discardStaging(UUID executionId);
}
