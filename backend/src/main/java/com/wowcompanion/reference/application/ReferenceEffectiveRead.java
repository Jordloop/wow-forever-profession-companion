package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface ReferenceEffectiveRead {
    record Identity(String profession, String subjectType, String contextKey, String subjectKey) {}

    record SourceValue(
            Object value,
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String verificationStatus,
            boolean eligible) {}

    record Subject(Identity identity, Map<String, List<SourceValue>> fields) {
        public Subject {
            fields = fields.entrySet().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(
                            Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        }
    }

    record FieldValue(
            Object sourceValue,
            List<SourceValue> sources,
            Object effectiveValue,
            String precedence,
            String verificationStatus,
            String sourceProvider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Long correctionId,
            String correctionEvidenceKind,
            String correctionEvidenceUrl,
            String correctionEvidenceNote,
            boolean unresolved) {}

    record ResolvedSubject(Identity identity, Map<String, FieldValue> fields) {
        public ResolvedSubject {
            fields = Map.copyOf(fields);
        }
    }

    List<ResolvedSubject> resolveBatch(List<Subject> subjects);
}
