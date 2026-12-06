package com.wowcompanion.synchronization.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.shared.domain.SyncCoverage;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;

public interface SyncRepository {
    record Execution(
            UUID id,
            SyncWorkflow workflow,
            String datasetKey,
            SyncTriggerType triggerType,
            String provider,
            String correlationId,
            SyncExecutionStatus status,
            String phase,
            Long progressCurrent,
            Long progressTotal,
            Instant queuedAt,
            Instant queueDeadlineAt,
            Instant executionDeadlineAt,
            Instant startedAt,
            Instant completedAt,
            Instant nextAttemptAt,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant publishedAt,
            boolean cached,
            String contentFingerprint,
            String failureCode,
            String failureReason,
            String previousFingerprint,
            SyncCoverage coverage) {
        public Execution(
                UUID id,
                SyncWorkflow workflow,
                String datasetKey,
                SyncTriggerType triggerType,
                String provider,
                String correlationId,
                SyncExecutionStatus status,
                String phase,
                Long progressCurrent,
                Long progressTotal,
                Instant queuedAt,
                Instant queueDeadlineAt,
                Instant executionDeadlineAt,
                Instant startedAt,
                Instant completedAt,
                Instant nextAttemptAt,
                Instant sourceObservedAt,
                Instant retrievedAt,
                Instant publishedAt,
                boolean cached,
                String contentFingerprint,
                String failureCode,
                String failureReason,
                String previousFingerprint) {
            this(id, workflow, datasetKey, triggerType, provider, correlationId, status, phase,
                    progressCurrent, progressTotal, queuedAt, queueDeadlineAt,
                    executionDeadlineAt, startedAt, completedAt, nextAttemptAt,
                    sourceObservedAt, retrievedAt, publishedAt, cached, contentFingerprint,
                    failureCode, failureReason, previousFingerprint, null);
        }
    }

    record ProviderAttempt(
            long id,
            UUID executionId,
            int attemptNumber,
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

    record WorkflowState(
            String workflow,
            String datasetKey,
            String status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            Instant observedAt,
            Instant retrievedAt,
            Instant publishedAt,
            Instant nextEligibleAt,
            String failureCode,
            String failureReason,
            String contentFingerprint,
            boolean cached,
            boolean fixtureBacked,
            SyncCoverage coverage) {
        public WorkflowState(
                String workflow,
                String datasetKey,
                String status,
                Instant lastAttemptAt,
                Instant lastSuccessAt,
                Instant observedAt,
                Instant retrievedAt,
                Instant publishedAt,
                Instant nextEligibleAt,
                String failureReason,
                String contentFingerprint,
                boolean cached,
                boolean fixtureBacked,
                SyncCoverage coverage) {
            this(workflow, datasetKey, status, lastAttemptAt, lastSuccessAt, observedAt,
                    retrievedAt, publishedAt, nextEligibleAt, null, failureReason,
                    contentFingerprint, cached, fixtureBacked, coverage);
        }

        public WorkflowState(
                String workflow,
                String datasetKey,
                String status,
                Instant lastAttemptAt,
                Instant lastSuccessAt,
                Instant observedAt,
                Instant retrievedAt,
                Instant publishedAt,
                Instant nextEligibleAt,
                String failureReason,
                String contentFingerprint,
                boolean cached,
                boolean fixtureBacked) {
            this(workflow, datasetKey, status, lastAttemptAt, lastSuccessAt, observedAt,
                    retrievedAt, publishedAt, nextEligibleAt, null, failureReason,
                    contentFingerprint, cached, fixtureBacked, null);
        }
    }

    void createExecution(Execution execution);

    Optional<Execution> activeExecution(SyncWorkflow workflow, String datasetKey);

    Optional<Execution> execution(UUID executionId);

    List<Execution> recentExecutions(
            SyncWorkflow workflow, String datasetKey, int limit, int offset);

    List<Execution> queuedExecutions(Instant now, int limit);

    boolean markRunning(UUID executionId, Instant now);

    List<Execution> runningExecutions(int limit);

    void recordDispatchRejected(UUID executionId);

    int expireQueued(Instant now);

    int expireRetryWaits(Instant now);

    List<Execution> interruptRunning(Instant now);

    boolean interruptRunning(UUID executionId, Instant now);

    List<Execution> pendingStagingCleanup(int limit);

    boolean completeStagingCleanup(UUID executionId);

    int nextAttemptNumber(UUID executionId);

    void startProviderAttempt(UUID executionId, int attemptNumber, String provider, Instant startedAt);

    void finishProviderAttempt(
            UUID executionId,
            int attemptNumber,
            Instant completedAt,
            String status,
            Instant retryAfterAt,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String failureCode,
            String failureReason);

    void updateProgress(UUID executionId, String phase, Long current, Long total);

    void updateCoverage(UUID executionId, SyncCoverage coverage);

    void setRetryWait(
            UUID executionId,
            Instant retryScheduledAt,
            Instant nextAttemptAt,
            String failureCode,
            String failureReason);

    void finishExecution(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason);

    void finishExecution(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason,
            Instant nextEligibleAt);

    void finishSuccess(
            UUID executionId,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant completedAt,
            Instant publishedAt,
            String fingerprint,
            boolean cached,
            Instant nextEligibleAt);

    void finishUnchanged(
            UUID executionId,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant completedAt,
            String fingerprint,
            boolean cached,
            Instant nextEligibleAt);

    void finishSuperseded(UUID executionId, Instant completedAt, String safeReason);

    List<WorkflowState> workflowStates();

    Optional<WorkflowState> workflowState(SyncWorkflow workflow, String datasetKey);

    List<ProviderAttempt> recentProviderAttempts(int limit, int offset);

    List<ProviderAttempt> providerAttempts(UUID executionId);

    List<UUID> retentionCandidates(Instant now, int limit);

    void deleteExpiredLogs(Instant cutoff);

    Optional<String> successfulFingerprint(SyncWorkflow workflow, String datasetKey);
}
