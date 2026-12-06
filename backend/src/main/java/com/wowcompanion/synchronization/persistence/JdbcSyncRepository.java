package com.wowcompanion.synchronization.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.shared.domain.SyncCoverage;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcSyncRepository implements SyncRepository {
    private static final String EXECUTION_SELECT = """
            SELECT e.*, w.content_fingerprint AS previous_fingerprint
            FROM sync_execution e
            LEFT JOIN sync_workflow w
              ON w.workflow = e.workflow AND w.dataset_key = e.dataset_key
            """;

    private final JdbcTemplate jdbc;

    public JdbcSyncRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void createExecution(Execution execution) {
        jdbc.update("""
                INSERT INTO sync_execution (
                    id, workflow, dataset_key, trigger_type, provider, correlation_id,
                    status, phase, progress_current, progress_total, queued_at,
                    queue_deadline_at, execution_deadline_at, started_at, completed_at, next_attempt_at,
                    source_observed_at, retrieved_at, published_at, source_cached,
                    content_fingerprint, failure_code, failure_reason
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                execution.id(),
                execution.workflow().key(),
                execution.datasetKey(),
                execution.triggerType().name(),
                execution.provider(),
                execution.correlationId(),
                execution.status().name(),
                execution.phase(),
                execution.progressCurrent(),
                execution.progressTotal(),
                timestamp(execution.queuedAt()),
                timestamp(execution.queueDeadlineAt()),
                timestamp(execution.executionDeadlineAt()),
                timestamp(execution.startedAt()),
                timestamp(execution.completedAt()),
                timestamp(execution.nextAttemptAt()),
                timestamp(execution.sourceObservedAt()),
                timestamp(execution.retrievedAt()),
                timestamp(execution.publishedAt()),
                execution.cached(),
                execution.contentFingerprint(),
                execution.failureCode(),
                execution.failureReason());
        if (execution.status() == SyncExecutionStatus.BLOCKED) {
            updateWorkflow(
                    execution.workflow(),
                    execution.datasetKey(),
                    execution.status().name(),
                    execution.queuedAt(),
                    null,
                    null,
                    null,
                    null,
                    execution.failureReason(),
                    null,
                    false);
        }
    }

    @Override
    public Optional<Execution> activeExecution(SyncWorkflow workflow, String datasetKey) {
        return jdbc.query(
                        EXECUTION_SELECT + """
                                WHERE e.workflow = ? AND e.dataset_key = ?
                                  AND e.status IN ('QUEUED', 'RUNNING', 'RETRY_WAIT')
                                ORDER BY e.queued_at
                                LIMIT 1
                                """,
                        EXECUTION_ROW,
                        workflow.key(),
                        datasetKey)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Execution> execution(UUID executionId) {
        return jdbc.query(
                        EXECUTION_SELECT + " WHERE e.id = ?",
                        EXECUTION_ROW,
                        executionId)
                .stream()
                .findFirst();
    }

    @Override
    public List<Execution> recentExecutions(
            SyncWorkflow workflow, String datasetKey, int limit, int offset) {
        return jdbc.query(
                EXECUTION_SELECT + """
                        WHERE (CAST(? AS VARCHAR) IS NULL OR e.workflow = ?)
                          AND (CAST(? AS VARCHAR) IS NULL OR e.dataset_key = ?)
                        ORDER BY e.queued_at DESC, e.id DESC
                        LIMIT ? OFFSET ?
                        """,
                EXECUTION_ROW,
                workflow == null ? null : workflow.key(),
                workflow == null ? null : workflow.key(),
                datasetKey,
                datasetKey,
                limit,
                offset);
    }

    @Override
    public List<Execution> queuedExecutions(Instant now, int limit) {
        return jdbc.query(
                EXECUTION_SELECT + """
                        WHERE e.status = 'QUEUED'
                           OR (e.status = 'RETRY_WAIT' AND e.next_attempt_at <= ?
                               AND e.execution_deadline_at > ?
                               AND e.phase <> 'CLEANUP_PENDING')
                        ORDER BY e.queued_at, e.id
                        LIMIT ?
                        """,
                EXECUTION_ROW,
                timestamp(now),
                timestamp(now),
                limit);
    }

    @Override
    public List<Execution> runningExecutions(int limit) {
        validateExecutionPageLimit(limit);
        return jdbc.query(
                EXECUTION_SELECT + """
                        WHERE e.status = 'RUNNING'
                        ORDER BY e.started_at, e.id
                        LIMIT ?
                        """,
                EXECUTION_ROW,
                limit);
    }

    @Override
    public boolean markRunning(UUID executionId, Instant now) {
        return jdbc.update("""
                UPDATE sync_execution
                SET status = 'RUNNING',
                    phase = 'FETCHING',
                    started_at = COALESCE(started_at, ?),
                    next_attempt_at = NULL,
                    failure_code = NULL,
                    failure_reason = NULL
                WHERE id = ?
                  AND (
                    status = 'QUEUED'
                    OR (status = 'RETRY_WAIT' AND next_attempt_at <= ?
                        AND execution_deadline_at > ?)
                  )
                """, timestamp(now), executionId, timestamp(now), timestamp(now)) == 1;
    }

    @Override
    public void recordDispatchRejected(UUID executionId) {
        jdbc.update("""
                UPDATE sync_execution
                SET failure_code = 'EXECUTOR_CAPACITY',
                    failure_reason = 'Synchronization is waiting for available worker capacity.'
                WHERE id = ? AND status IN ('QUEUED', 'RETRY_WAIT')
                """, executionId);
    }

    @Override
    public int expireQueued(Instant now) {
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = 'QUEUE_EXPIRED',
                    phase = 'COMPLETE',
                    completed_at = ?,
                    failure_code = 'QUEUE_DEADLINE_EXCEEDED',
                    failure_reason = 'Synchronization could not be dispatched before its queue deadline.'
                WHERE status = 'QUEUED' AND queue_deadline_at <= ?
                """, timestamp(now), timestamp(now));
        if (changed > 0) {
            jdbc.update("""
                    UPDATE sync_workflow w
                    SET status = 'QUEUE_EXPIRED',
                        last_attempt_at = ?,
                        failure_reason = 'Synchronization could not be dispatched before its queue deadline.'
                    WHERE EXISTS (
                        SELECT 1 FROM sync_execution e
                        WHERE e.workflow = w.workflow AND e.dataset_key = w.dataset_key
                          AND e.status = 'QUEUE_EXPIRED' AND e.completed_at = ?
                    )
                    """, timestamp(now), timestamp(now));
        }
        return changed;
    }

    @Override
    public int expireRetryWaits(Instant now) {
        List<Execution> expired = jdbc.query(
                EXECUTION_SELECT + """
                        WHERE e.status = 'RETRY_WAIT' AND e.execution_deadline_at <= ?
                        """,
                EXECUTION_ROW,
                timestamp(now));
        int changed = 0;
        for (Execution execution : expired) {
            int updated = jdbc.update("""
                    UPDATE sync_execution
                    SET status = 'FAILED_RETRY_EXHAUSTED',
                        phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                     THEN 'CLEANUP_PENDING' ELSE 'COMPLETE' END,
                        completed_at = ?,
                        next_attempt_at = NULL,
                        failure_code = 'EXECUTION_DEADLINE_EXCEEDED',
                        failure_reason = 'The synchronization retry window expired before another attempt started.'
                    WHERE id = ? AND status = 'RETRY_WAIT'
                    """, timestamp(now), execution.id());
            if (updated == 1) {
                changed++;
                updateWorkflow(
                        execution.workflow(),
                        execution.datasetKey(),
                        SyncExecutionStatus.FAILED_RETRY_EXHAUSTED.name(),
                        now,
                        null,
                        null,
                        null,
                        null,
                        "The synchronization retry window expired before another attempt started.",
                        execution.previousFingerprint(),
                        false);
            }
        }
        return changed;
    }

    @Override
    @Transactional
    public List<Execution> interruptRunning(Instant now) {
        List<Execution> running = jdbc.query(
                EXECUTION_SELECT + " WHERE e.status = 'RUNNING'", EXECUTION_ROW);
        List<Execution> interrupted = new java.util.ArrayList<>();
        for (Execution execution : running) {
            if (interruptRunning(execution.id(), now)) {
                interrupted.add(execution);
            }
        }
        return interrupted;
    }

    @Override
    @Transactional
    public boolean interruptRunning(UUID executionId, Instant now) {
        Optional<Execution> maybeExecution = execution(executionId);
        if (maybeExecution.isEmpty()) {
            return false;
        }
        Execution execution = maybeExecution.get();
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = 'INTERRUPTED',
                    phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                 THEN 'CLEANUP_PENDING' ELSE 'COMPLETE' END,
                    completed_at = ?,
                    failure_code = 'WORKER_ABANDONED',
                    failure_reason = 'The synchronization worker stopped before this run completed.'
                WHERE id = ? AND status = 'RUNNING'
                """, timestamp(now), executionId);
        if (changed != 1) {
            return false;
        }
        jdbc.update("""
                UPDATE sync_attempt
                SET completed_at = ?,
                    status = 'INTERRUPTED',
                    failure_code = 'WORKER_ABANDONED',
                    safe_failure_reason = 'The synchronization worker stopped before this run completed.',
                    failure_reason = 'The synchronization worker stopped before this run completed.'
                WHERE execution_id = ? AND status = 'RUNNING'
                """, timestamp(now), executionId);
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                SyncExecutionStatus.INTERRUPTED.name(),
                now,
                null,
                null,
                null,
                null,
                "The synchronization worker stopped before this run completed.",
                execution.previousFingerprint(),
                false);
        return true;
    }

    @Override
    public List<Execution> pendingStagingCleanup(int limit) {
        validateExecutionPageLimit(limit);
        return jdbc.query(
                EXECUTION_SELECT + """
                        WHERE e.phase = 'CLEANUP_PENDING'
                          AND e.workflow IN ('current-market', 'profession-reference')
                          AND (e.status = 'RETRY_WAIT' OR e.status IN (
                              'SUCCEEDED', 'UNCHANGED', 'SUPERSEDED', 'BLOCKED',
                              'FAILED_PERMANENT', 'FAILED_RETRY_EXHAUSTED',
                              'DEFERRED_RATE_LIMIT', 'INTERRUPTED',
                              'REJECTED_CAPACITY', 'QUEUE_EXPIRED'
                          ))
                        ORDER BY e.completed_at NULLS FIRST, e.queued_at, e.id
                        LIMIT ?
                        """,
                EXECUTION_ROW,
                limit);
    }

    @Override
    public boolean completeStagingCleanup(UUID executionId) {
        return jdbc.update("""
                UPDATE sync_execution
                SET phase = CASE WHEN status = 'RETRY_WAIT' THEN 'RETRY_WAIT' ELSE 'COMPLETE' END
                WHERE id = ? AND phase = 'CLEANUP_PENDING'
                  AND (status = 'RETRY_WAIT' OR status IN (
                      'SUCCEEDED', 'UNCHANGED', 'SUPERSEDED', 'BLOCKED',
                      'FAILED_PERMANENT', 'FAILED_RETRY_EXHAUSTED',
                      'DEFERRED_RATE_LIMIT', 'INTERRUPTED',
                      'REJECTED_CAPACITY', 'QUEUE_EXPIRED'
                  ))
                """, executionId) == 1;
    }

    private static void validateExecutionPageLimit(int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Synchronization execution batch limit is invalid.");
        }
    }

    @Override
    public int nextAttemptNumber(UUID executionId) {
        Integer number = jdbc.queryForObject("""
                SELECT COALESCE(MAX(attempt_number), 0) + 1
                FROM sync_attempt
                WHERE execution_id = ?
                """, Integer.class, executionId);
        return number == null ? 1 : number;
    }

    @Override
    public void startProviderAttempt(
            UUID executionId, int attemptNumber, String provider, Instant startedAt) {
        Execution execution = execution(executionId)
                .orElseThrow(() -> new IllegalStateException("Synchronization execution disappeared."));
        jdbc.update("""
                INSERT INTO sync_attempt (
                    workflow, started_at, status, execution_id, attempt_number, provider
                ) VALUES (?, ?, 'RUNNING', ?, ?, ?)
                """,
                execution.workflow().key(),
                timestamp(startedAt),
                executionId,
                attemptNumber,
                provider);
        jdbc.update("""
                UPDATE sync_execution
                SET provider = ?, phase = 'FETCHING', progress_current = NULL, progress_total = NULL
                WHERE id = ? AND status = 'RUNNING'
                """, provider, executionId);
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                SyncExecutionStatus.RUNNING.name(),
                startedAt,
                null,
                null,
                null,
                null,
                null,
                execution.previousFingerprint(),
                false);
    }

    @Override
    public void finishProviderAttempt(
            UUID executionId,
            int attemptNumber,
            Instant completedAt,
            String status,
            Instant retryAfterAt,
            Instant sourceObservedAt,
            Instant retrievedAt,
            String failureCode,
            String failureReason) {
        jdbc.update("""
                UPDATE sync_attempt
                SET completed_at = ?,
                    status = ?,
                    retry_after_at = ?,
                    source_observed_at = ?,
                    retrieved_at = ?,
                    failure_code = ?,
                    safe_failure_reason = ?,
                    failure_reason = ?
                WHERE execution_id = ? AND attempt_number = ? AND status = 'RUNNING'
                """,
                timestamp(completedAt),
                status,
                timestamp(retryAfterAt),
                timestamp(sourceObservedAt),
                timestamp(retrievedAt),
                failureCode,
                failureReason,
                failureReason,
                executionId,
                attemptNumber);
    }

    @Override
    public void updateProgress(UUID executionId, String phase, Long current, Long total) {
        jdbc.update("""
                UPDATE sync_execution
                SET phase = ?, progress_current = ?, progress_total = ?
                WHERE id = ? AND status = 'RUNNING'
                """, phase, current, total, executionId);
    }

    @Override
    public void updateCoverage(UUID executionId, SyncCoverage coverage) {
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET transport_record_count = ?,
                    rights_cleared_record_count = ?,
                    usable_record_count = ?,
                    excluded_rights_record_count = ?,
                    excluded_contract_record_count = ?
                WHERE id = ? AND status = 'RUNNING'
                """,
                coverage.transportRecords(),
                coverage.rightsClearedRecords(),
                coverage.usableRecords(),
                coverage.excludedRightsRecords(),
                coverage.excludedContractRecords(),
                executionId);
        if (changed != 1) {
            throw new IllegalStateException("Synchronization coverage could not be recorded.");
        }
    }

    @Override
    public void setRetryWait(
            UUID executionId,
            Instant retryScheduledAt,
            Instant nextAttemptAt,
            String failureCode,
            String failureReason) {
        Optional<Execution> maybeExecution = execution(executionId);
        if (maybeExecution.isEmpty()) {
            return;
        }
        Execution execution = maybeExecution.get();
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = 'RETRY_WAIT',
                    phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                 THEN 'CLEANUP_PENDING' ELSE 'RETRY_WAIT' END,
                    next_attempt_at = ?,
                    failure_code = ?,
                    failure_reason = ?
                WHERE id = ? AND status = 'RUNNING'
                """,
                timestamp(nextAttemptAt), failureCode, failureReason, executionId);
        if (changed != 1) {
            return;
        }
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                SyncExecutionStatus.RETRY_WAIT.name(),
                retryScheduledAt,
                null,
                null,
                null,
                null,
                failureReason,
                execution.previousFingerprint(),
                false);
    }

    @Override
    @Transactional
    public void finishExecution(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason) {
        finishExecutionInternal(executionId, status, completedAt, failureCode, failureReason, null);
    }

    @Override
    @Transactional
    public void finishExecution(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason,
            Instant nextEligibleAt) {
        finishExecutionInternal(
                executionId, status, completedAt, failureCode, failureReason, nextEligibleAt);
    }

    private void finishExecutionInternal(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason,
            Instant nextEligibleAt) {
        if (!status.isTerminal()) {
            throw new IllegalArgumentException("Only terminal execution statuses can finish a run.");
        }
        Optional<Execution> maybeExecution = execution(executionId);
        if (maybeExecution.isEmpty()) {
            return;
        }
        Execution execution = maybeExecution.get();
        if (!execution.status().canTransitionTo(status)) {
            throw new IllegalStateException("Illegal synchronization execution state transition.");
        }
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = ?,
                    phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                 THEN 'CLEANUP_PENDING' ELSE 'COMPLETE' END,
                    completed_at = ?,
                    next_attempt_at = NULL,
                    failure_code = ?,
                    failure_reason = ?
                WHERE id = ? AND status IN ('RUNNING', 'RETRY_WAIT', 'QUEUED')
                """,
                status.name(),
                timestamp(completedAt),
                failureCode,
                failureReason,
                executionId);
        if (changed != 1) {
            return;
        }
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                status.name(),
                completedAt,
                null,
                null,
                null,
                null,
                failureReason,
                execution.previousFingerprint(),
                false);
        if (nextEligibleAt != null) {
            jdbc.update("""
                    UPDATE sync_workflow
                    SET next_eligible_at = GREATEST(COALESCE(next_eligible_at, ?), ?)
                    WHERE workflow = ? AND dataset_key = ?
                    """,
                    timestamp(nextEligibleAt),
                    timestamp(nextEligibleAt),
                    execution.workflow().key(),
                    execution.datasetKey());
        }
    }

    @Override
    public void finishSuccess(
            UUID executionId,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant completedAt,
            Instant publishedAt,
            String fingerprint,
            boolean cached,
            Instant nextEligibleAt) {
        Execution execution = execution(executionId)
                .orElseThrow(() -> new IllegalStateException("Synchronization execution disappeared."));
        if (!execution.status().canTransitionTo(SyncExecutionStatus.SUCCEEDED)) {
            throw new IllegalStateException("Illegal synchronization execution state transition.");
        }
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = 'SUCCEEDED',
                    phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                 THEN 'CLEANUP_PENDING' ELSE 'COMPLETE' END,
                    completed_at = ?,
                    next_attempt_at = NULL,
                    source_observed_at = ?,
                    retrieved_at = ?,
                    published_at = ?,
                    source_cached = ?,
                    content_fingerprint = ?,
                    failure_code = NULL,
                    failure_reason = NULL
                WHERE id = ? AND status = 'RUNNING'
                """,
                timestamp(completedAt),
                timestamp(sourceObservedAt),
                timestamp(retrievedAt),
                timestamp(publishedAt),
                cached,
                fingerprint,
                executionId);
        if (changed != 1) {
            throw new IllegalStateException("Synchronization execution could not be completed successfully.");
        }
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                SyncExecutionStatus.SUCCEEDED.name(),
                execution.startedAt(),
                completedAt,
                sourceObservedAt,
                retrievedAt,
                publishedAt,
                null,
                fingerprint,
                cached);
        updateWorkflowCoverage(execution.workflow(), execution.datasetKey(), execution.coverage());
        jdbc.update("""
                UPDATE sync_workflow
                SET next_eligible_at = ?, fixture_backed = FALSE
                WHERE workflow = ? AND dataset_key = ?
                """, timestamp(nextEligibleAt), execution.workflow().key(), execution.datasetKey());
    }

    @Override
    public void finishUnchanged(
            UUID executionId,
            Instant sourceObservedAt,
            Instant retrievedAt,
            Instant completedAt,
            String fingerprint,
            boolean cached,
            Instant nextEligibleAt) {
        Execution execution = execution(executionId)
                .orElseThrow(() -> new IllegalStateException("Synchronization execution disappeared."));
        if (!execution.status().canTransitionTo(SyncExecutionStatus.UNCHANGED)) {
            throw new IllegalStateException("Illegal synchronization execution state transition.");
        }
        int changed = jdbc.update("""
                UPDATE sync_execution
                SET status = 'UNCHANGED',
                    phase = CASE WHEN workflow IN ('current-market', 'profession-reference')
                                 THEN 'CLEANUP_PENDING' ELSE 'COMPLETE' END,
                    completed_at = ?,
                    next_attempt_at = NULL,
                    source_observed_at = ?,
                    retrieved_at = ?,
                    published_at = NULL,
                    source_cached = ?,
                    content_fingerprint = ?,
                    failure_code = NULL,
                    failure_reason = NULL
                WHERE id = ? AND status = 'RUNNING'
                """,
                timestamp(completedAt),
                timestamp(sourceObservedAt),
                timestamp(retrievedAt),
                cached,
                fingerprint,
                executionId);
        if (changed != 1) {
            throw new IllegalStateException("Synchronization execution could not be completed unchanged.");
        }
        updateWorkflow(
                execution.workflow(),
                execution.datasetKey(),
                SyncExecutionStatus.UNCHANGED.name(),
                execution.startedAt(),
                completedAt,
                sourceObservedAt,
                retrievedAt,
                null,
                null,
                fingerprint,
                cached);
        updateWorkflowCoverage(execution.workflow(), execution.datasetKey(), execution.coverage());
        jdbc.update("""
                UPDATE sync_workflow
                SET next_eligible_at = ?
                WHERE workflow = ? AND dataset_key = ?
                """,
                timestamp(nextEligibleAt),
                execution.workflow().key(),
                execution.datasetKey());
    }

    @Override
    public void finishSuperseded(UUID executionId, Instant completedAt, String safeReason) {
        finishExecution(
                executionId,
                SyncExecutionStatus.SUPERSEDED,
                completedAt,
                "SOURCE_OBSERVATION_OUT_OF_ORDER",
                safeReason);
    }

    @Override
    public List<WorkflowState> workflowStates() {
        return jdbc.query("""
                SELECT state.workflow, state.dataset_key, state.status,
                       state.last_attempt_at, state.last_success_at, state.observed_at,
                       state.last_retrieved_at, state.last_published_at, state.next_eligible_at,
                       (SELECT execution.failure_code
                        FROM sync_execution execution
                        WHERE execution.workflow = state.workflow
                          AND execution.dataset_key = state.dataset_key
                        ORDER BY execution.queued_at DESC, execution.id DESC
                        LIMIT 1) AS failure_code,
                       state.failure_reason, state.content_fingerprint, state.source_cached,
                       state.fixture_backed, state.transport_record_count,
                       state.rights_cleared_record_count, state.usable_record_count,
                       state.excluded_rights_record_count, state.excluded_contract_record_count
                FROM sync_workflow state
                ORDER BY state.workflow, state.dataset_key
                """,
                (rs, rowNum) -> new WorkflowState(
                        rs.getString("workflow"),
                        rs.getString("dataset_key"),
                        rs.getString("status"),
                        instant(rs, "last_attempt_at"),
                        instant(rs, "last_success_at"),
                        instant(rs, "observed_at"),
                        instant(rs, "last_retrieved_at"),
                        instant(rs, "last_published_at"),
                        instant(rs, "next_eligible_at"),
                        rs.getString("failure_code"),
                        rs.getString("failure_reason"),
                        rs.getString("content_fingerprint"),
                        rs.getBoolean("source_cached"),
                        rs.getBoolean("fixture_backed"),
                        coverage(rs)));
    }

    @Override
    public Optional<WorkflowState> workflowState(SyncWorkflow workflow, String datasetKey) {
        return jdbc.query("""
                        SELECT state.workflow, state.dataset_key, state.status,
                               state.last_attempt_at, state.last_success_at, state.observed_at,
                               state.last_retrieved_at, state.last_published_at, state.next_eligible_at,
                               (SELECT execution.failure_code
                                FROM sync_execution execution
                                WHERE execution.workflow = state.workflow
                                  AND execution.dataset_key = state.dataset_key
                                ORDER BY execution.queued_at DESC, execution.id DESC
                                LIMIT 1) AS failure_code,
                               state.failure_reason, state.content_fingerprint, state.source_cached,
                               state.fixture_backed, state.transport_record_count,
                               state.rights_cleared_record_count, state.usable_record_count,
                               state.excluded_rights_record_count, state.excluded_contract_record_count
                        FROM sync_workflow state
                        WHERE state.workflow = ? AND state.dataset_key = ?
                        """,
                        (rs, rowNum) -> new WorkflowState(
                                rs.getString("workflow"),
                                rs.getString("dataset_key"),
                                rs.getString("status"),
                                instant(rs, "last_attempt_at"),
                                instant(rs, "last_success_at"),
                                instant(rs, "observed_at"),
                                instant(rs, "last_retrieved_at"),
                                instant(rs, "last_published_at"),
                                instant(rs, "next_eligible_at"),
                                rs.getString("failure_code"),
                                rs.getString("failure_reason"),
                                rs.getString("content_fingerprint"),
                                rs.getBoolean("source_cached"),
                                rs.getBoolean("fixture_backed"),
                                coverage(rs)),
                        workflow.key(),
                        datasetKey)
                .stream()
                .findFirst();
    }

    @Override
    public List<ProviderAttempt> recentProviderAttempts(int limit, int offset) {
        return jdbc.query("""
                SELECT id, execution_id, attempt_number, workflow, provider, started_at,
                       completed_at, status, retry_after_at, source_observed_at, retrieved_at,
                       failure_code, safe_failure_reason
                FROM sync_attempt
                WHERE execution_id IS NOT NULL
                ORDER BY started_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, ATTEMPT_ROW, limit, offset);
    }

    @Override
    public List<ProviderAttempt> providerAttempts(UUID executionId) {
        return jdbc.query("""
                SELECT id, execution_id, attempt_number, workflow, provider, started_at,
                       completed_at, status, retry_after_at, source_observed_at, retrieved_at,
                       failure_code, safe_failure_reason
                FROM sync_attempt
                WHERE execution_id = ?
                ORDER BY attempt_number
                """, ATTEMPT_ROW, executionId);
    }

    @Override
    public List<UUID> retentionCandidates(Instant now, int limit) {
        if (now == null || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Retention candidate queries require a timestamp and a limit from 1 to 100.");
        }
        return jdbc.query("""
                SELECT e.id
                FROM sync_execution e
                WHERE e.retention_after IS NOT NULL
                  AND e.retention_after <= ?
                  AND e.status NOT IN ('QUEUED', 'RUNNING', 'RETRY_WAIT')
                  AND NOT EXISTS (
                      SELECT 1
                      FROM sync_execution newer
                      WHERE newer.workflow = e.workflow
                        AND newer.dataset_key = e.dataset_key
                        AND (newer.queued_at > e.queued_at
                             OR (newer.queued_at = e.queued_at AND newer.id > e.id))
                  )
                ORDER BY e.retention_after, e.queued_at, e.id
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                timestamp(now),
                limit);
    }

    @Override
    public void deleteExpiredLogs(Instant cutoff) {
        jdbc.update("""
                DELETE FROM sync_attempt attempt
                WHERE COALESCE(attempt.completed_at, attempt.started_at) < ?
                  AND NOT EXISTS (
                      SELECT 1 FROM sync_execution execution
                      WHERE execution.id = attempt.execution_id
                        AND execution.status IN ('QUEUED', 'RUNNING', 'RETRY_WAIT')
                  )
                """, timestamp(cutoff));
        jdbc.update("""
                DELETE FROM sync_execution
                WHERE status NOT IN ('QUEUED', 'RUNNING', 'RETRY_WAIT')
                  AND COALESCE(completed_at, queued_at) < ?
                """, timestamp(cutoff));
    }

    @Override
    public Optional<String> successfulFingerprint(SyncWorkflow workflow, String datasetKey) {
        return jdbc.query("""
                        SELECT content_fingerprint
                        FROM sync_workflow
                        WHERE workflow = ? AND dataset_key = ? AND fixture_backed = FALSE
                        """,
                        (rs, rowNum) -> rs.getString(1),
                        workflow.key(),
                        datasetKey)
                .stream()
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    private void updateWorkflow(
            SyncWorkflow workflow,
            String datasetKey,
            String status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            Instant observedAt,
            Instant retrievedAt,
            Instant publishedAt,
            String failureReason,
            String fingerprint,
            boolean cached) {
        jdbc.update("""
                INSERT INTO sync_workflow (
                    workflow, dataset_key, status, last_attempt_at, last_success_at,
                    observed_at, last_retrieved_at, last_published_at, failure_reason,
                    content_fingerprint, source_cached, fixture_backed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE)
                ON CONFLICT (workflow, dataset_key) DO UPDATE SET
                    status = EXCLUDED.status,
                    last_attempt_at = COALESCE(EXCLUDED.last_attempt_at, sync_workflow.last_attempt_at),
                    last_success_at = COALESCE(EXCLUDED.last_success_at, sync_workflow.last_success_at),
                    observed_at = CASE
                        WHEN EXCLUDED.observed_at IS NOT NULL
                             AND (sync_workflow.observed_at IS NULL
                                  OR EXCLUDED.observed_at > sync_workflow.observed_at)
                        THEN EXCLUDED.observed_at
                        ELSE sync_workflow.observed_at
                    END,
                    last_retrieved_at = COALESCE(EXCLUDED.last_retrieved_at, sync_workflow.last_retrieved_at),
                    last_published_at = COALESCE(EXCLUDED.last_published_at, sync_workflow.last_published_at),
                    failure_reason = EXCLUDED.failure_reason,
                    content_fingerprint = COALESCE(EXCLUDED.content_fingerprint, sync_workflow.content_fingerprint),
                    source_cached = CASE
                        WHEN EXCLUDED.content_fingerprint IS NOT NULL THEN EXCLUDED.source_cached
                        ELSE sync_workflow.source_cached
                    END
                """,
                workflow.key(),
                datasetKey,
                status,
                timestamp(lastAttemptAt),
                timestamp(lastSuccessAt),
                timestamp(observedAt),
                timestamp(retrievedAt),
                timestamp(publishedAt),
                failureReason,
                fingerprint,
                cached);
    }

    private void updateWorkflowCoverage(
            SyncWorkflow workflow, String datasetKey, SyncCoverage coverage) {
        if (coverage == null) {
            return;
        }
        jdbc.update("""
                UPDATE sync_workflow
                SET transport_record_count = ?,
                    rights_cleared_record_count = ?,
                    usable_record_count = ?,
                    excluded_rights_record_count = ?,
                    excluded_contract_record_count = ?
                WHERE workflow = ? AND dataset_key = ?
                """,
                coverage.transportRecords(),
                coverage.rightsClearedRecords(),
                coverage.usableRecords(),
                coverage.excludedRightsRecords(),
                coverage.excludedContractRecords(),
                workflow.key(),
                datasetKey);
    }

    private static SyncCoverage coverage(ResultSet rs) throws SQLException {
        Long transport = nullableLong(rs, "transport_record_count");
        Long rightsCleared = nullableLong(rs, "rights_cleared_record_count");
        Long usable = nullableLong(rs, "usable_record_count");
        Long excludedRights = nullableLong(rs, "excluded_rights_record_count");
        Long excludedContract = nullableLong(rs, "excluded_contract_record_count");
        if (transport == null && rightsCleared == null && usable == null
                && excludedRights == null && excludedContract == null) {
            return null;
        }
        if (transport == null || rightsCleared == null || usable == null
                || excludedRights == null || excludedContract == null) {
            throw new IllegalStateException("Persisted synchronization coverage is incomplete.");
        }
        return new SyncCoverage(
                transport, rightsCleared, usable, excludedRights, excludedContract);
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static final RowMapper<Execution> EXECUTION_ROW = (rs, rowNum) -> new Execution(
            rs.getObject("id", UUID.class),
            SyncWorkflow.fromKey(rs.getString("workflow")),
            rs.getString("dataset_key"),
            SyncTriggerType.valueOf(rs.getString("trigger_type")),
            rs.getString("provider"),
            rs.getString("correlation_id"),
            SyncExecutionStatus.valueOf(rs.getString("status")),
            rs.getString("phase"),
            nullableLong(rs, "progress_current"),
            nullableLong(rs, "progress_total"),
            instant(rs, "queued_at"),
            instant(rs, "queue_deadline_at"),
            instant(rs, "execution_deadline_at"),
            instant(rs, "started_at"),
            instant(rs, "completed_at"),
            instant(rs, "next_attempt_at"),
            instant(rs, "source_observed_at"),
            instant(rs, "retrieved_at"),
            instant(rs, "published_at"),
            rs.getBoolean("source_cached"),
            rs.getString("content_fingerprint"),
            rs.getString("failure_code"),
            rs.getString("failure_reason"),
            rs.getString("previous_fingerprint"),
            coverage(rs));

    private static final RowMapper<ProviderAttempt> ATTEMPT_ROW = (rs, rowNum) -> {
        UUID executionId = rs.getObject("execution_id", UUID.class);
        Integer attemptNumber = (Integer) rs.getObject("attempt_number");
        return new ProviderAttempt(
                rs.getLong("id"),
                executionId,
                attemptNumber == null ? 0 : attemptNumber,
                rs.getString("workflow"),
                rs.getString("provider"),
                instant(rs, "started_at"),
                instant(rs, "completed_at"),
                rs.getString("status"),
                instant(rs, "retry_after_at"),
                instant(rs, "source_observed_at"),
                instant(rs, "retrieved_at"),
                rs.getString("failure_code"),
                rs.getString("safe_failure_reason"));
    };

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
