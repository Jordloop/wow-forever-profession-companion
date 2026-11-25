package com.wowcompanion.reference.application;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class ReferenceSourcePolicy {
    private static final Comparator<ReferenceEffectiveRead.SourceValue> SOURCE_ORDER =
            Comparator.comparingInt(ReferenceSourcePolicy::sourcePriority)
                    .thenComparing(
                            ReferenceEffectiveRead.SourceValue::sourceObservedAt,
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(
                            ReferenceEffectiveRead.SourceValue::retrievedAt,
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(
                            ReferenceEffectiveRead.SourceValue::provider,
                            Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER))
                    .thenComparing(
                            ReferenceEffectiveRead.SourceValue::provenance,
                            Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparing(value -> String.valueOf(value.value()));

    private ReferenceSourcePolicy() {}

    public static boolean isEligible(ReferenceEffectiveRead.SourceValue source) {
        return isEligible(source.provider(), source.provenance(),
                source.sourceObservedAt(), source.retrievedAt());
    }

    public static boolean isEligible(
            String provider,
            String provenance,
            java.time.Instant sourceObservedAt,
            java.time.Instant retrievedAt) {
        return "FOREVERDB".equals(provider)
                && provenance != null
                && !provenance.isBlank()
                && sourceObservedAt != null
                && retrievedAt != null
                && !sourceObservedAt.isAfter(retrievedAt);
    }

    public static List<ReferenceEffectiveRead.SourceValue> orderObservations(
            List<ReferenceEffectiveRead.SourceValue> sources) {
        return sources.stream().sorted(SOURCE_ORDER).toList();
    }

    public static Optional<ReferenceEffectiveRead.SourceValue> primarySource(
            List<ReferenceEffectiveRead.SourceValue> sources) {
        return sources.stream()
                .filter(ReferenceSourcePolicy::isEligible)
                .filter(source -> source.value() != null)
                .min(SOURCE_ORDER);
    }

    private static int sourcePriority(ReferenceEffectiveRead.SourceValue source) {
        return "PROVIDER".equals(source.sourceKind()) ? 0
                : "LEGACY".equals(source.sourceKind()) ? 1 : 2;
    }
}
