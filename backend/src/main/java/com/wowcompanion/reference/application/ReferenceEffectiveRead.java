package com.wowcompanion.reference.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.wowcompanion.shared.domain.ProviderSource;

public interface ReferenceEffectiveRead {
    record Identity(String profession, String subjectType, String contextKey, String subjectKey) {}

    record SourceValue(
            Object value,
            String provider,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String verificationStatus,
            String sourceKind,
            boolean eligible,
            List<ProviderSource> sources) {
        public SourceValue(
                Object value,
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                String verificationStatus,
                String sourceKind) {
            this(value, provider, provenance, sourceObservedAt, retrievedAt,
                    verificationStatus, sourceKind, false, List.of());
        }

        public SourceValue(
                Object value,
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                String verificationStatus,
                String sourceKind,
                boolean eligible) {
            this(value, provider, provenance, sourceObservedAt, retrievedAt,
                    verificationStatus, sourceKind, eligible, List.of());
        }

        public SourceValue(
                Object value,
                String provider,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt,
                String verificationStatus,
                String sourceKind,
                List<ProviderSource> sources) {
            this(value, provider, provenance, sourceObservedAt, retrievedAt,
                    verificationStatus, sourceKind, false, sources);
        }

        public SourceValue {
            eligible = ReferenceSourcePolicy.isEligible(
                    provider, provenance, sourceObservedAt, retrievedAt);
            sources = List.copyOf(sources);
        }
    }

    record ManualAssertionValue(
            Object value,
            String verificationStatus,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote,
            Instant confirmedAt,
            String provenance) {}

    record Subject(
            Identity identity,
            Map<String, List<SourceValue>> fields,
            Map<String, List<ManualAssertionValue>> assertions) {
        public Subject {
            fields = fields.entrySet().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(
                            Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
            assertions = assertions.entrySet().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(
                            Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        }

        public Subject(Identity identity, Map<String, List<SourceValue>> fields) {
            this(identity, fields, Map.of());
        }
    }

    record FieldValue(
            Object sourceValue,
            List<SourceValue> sources,
            List<ManualAssertionValue> assertions,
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
            boolean unresolved) {
        public FieldValue {
            sources = List.copyOf(sources);
            assertions = List.copyOf(assertions);
        }
    }

    record ResolvedSubject(Identity identity, Map<String, FieldValue> fields) {
        public ResolvedSubject {
            fields = Map.copyOf(fields);
        }
    }

    List<ResolvedSubject> resolveBatch(List<Subject> subjects);

    List<Map<String, Object>> professionReference(String profession);
}
