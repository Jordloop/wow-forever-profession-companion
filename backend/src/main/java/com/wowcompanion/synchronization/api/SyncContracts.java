package com.wowcompanion.synchronization.api;

import java.time.Instant;
import java.util.UUID;

import com.wowcompanion.shared.domain.SyncCoverage;

public final class SyncContracts {
    private SyncContracts() {}

    public record WorkflowStatus(
            String workflow,
            String datasetKey,
            String provider,
            String availability,
            String status,
            String phase,
            Long progressCurrent,
            Long progressTotal,
            UUID activeExecutionId,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            Instant observedAt,
            Instant retrievedAt,
            Instant publishedAt,
            Instant nextEligibleAt,
            String contentFingerprint,
            boolean cached,
            String failureReason,
            SyncCoverage coverage) {}

    public record ExecutionView(
            UUID id,
            String workflow,
            String datasetKey,
            String triggerType,
            String provider,
            String correlationId,
            String status,
            String phase,
            Long progressCurrent,
            Long progressTotal,
            Instant queuedAt,
            Instant startedAt,
            Instant completedAt,
            Instant nextAttemptAt,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant publishedAt,
            boolean cached,
            String failureCode,
            String failureReason,
            SyncCoverage coverage) {}

    public record ProviderAttemptView(
            long id,
            UUID executionId,
            Integer attemptNumber,
            String workflow,
            String provider,
            Instant startedAt,
            Instant completedAt,
            String status,
            Instant retryAfterAt,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String failureCode,
            String failureReason) {}

    public record MarketScopeRequest(String region, String ruleset, String faction) {}
}
