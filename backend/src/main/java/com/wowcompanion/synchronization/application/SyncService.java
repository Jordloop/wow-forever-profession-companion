package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import com.wowcompanion.synchronization.api.SyncContracts.ExecutionView;
import com.wowcompanion.synchronization.api.SyncContracts.MarketScopeRequest;
import com.wowcompanion.synchronization.api.SyncContracts.ProviderAttemptView;
import com.wowcompanion.synchronization.api.SyncContracts.WorkflowStatus;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import com.wowcompanion.synchronization.persistence.SyncRepository.ProviderAttempt;
import com.wowcompanion.synchronization.persistence.SyncRepository.WorkflowState;
import com.wowcompanion.synchronization.provider.SyncProvider;
import com.wowcompanion.market.application.MarketScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class SyncService {
    private static final String GLOBAL_DATASET = "GLOBAL";

    private final SyncRepository repository;
    private final SyncProviderRegistry providers;
    private final SyncRetryPolicy retryPolicy;
    private final Clock clock;
    private final Duration queueTimeout;
    private final Duration scheduledInterval;
    private final MarketScope defaultMarket;

    public SyncService(
            SyncRepository repository,
            SyncProviderRegistry providers,
            SyncRetryPolicy retryPolicy,
            Clock clock,
            @Value("${app.synchronization.queue-timeout-seconds:300}") long queueTimeoutSeconds,
            @Value("${app.synchronization.scheduled-interval-hours:1}") long scheduledIntervalHours,
            @Value("${app.synchronization.default-market.region:${app.market.region:US}}") String region,
            @Value("${app.synchronization.default-market.ruleset:${app.market.ruleset:Normal}}") String ruleset,
            @Value("${app.synchronization.default-market.faction:${app.market.faction:Alliance}}") String faction) {
        if (queueTimeoutSeconds < 1 || scheduledIntervalHours < 1) {
            throw new IllegalArgumentException("Synchronization intervals must be positive.");
        }
        boolean hasAnyMarketValue = nonBlank(region) || nonBlank(ruleset) || nonBlank(faction);
        if (hasAnyMarketValue && !(nonBlank(region) && nonBlank(ruleset) && nonBlank(faction))) {
            throw new IllegalArgumentException("All default market scope values must be configured together.");
        }
        this.repository = repository;
        this.providers = providers;
        this.retryPolicy = retryPolicy;
        this.clock = clock;
        this.queueTimeout = Duration.ofSeconds(queueTimeoutSeconds);
        this.scheduledInterval = Duration.ofHours(scheduledIntervalHours);
        this.defaultMarket = hasAnyMarketValue ? new MarketScope(region, ruleset, faction) : null;
    }

    public List<WorkflowStatus> status() {
        List<WorkflowState> states = repository.workflowStates();
        List<WorkflowStatus> result = new ArrayList<>();
        for (SyncWorkflow workflow : SyncWorkflow.values()) {
            String providerId = providers.provider(workflow)
                    .map(SyncProvider::providerId)
                    .orElse(null);
            ProviderAvailability availability = providers.provider(workflow)
                    .map(SyncProvider::availability)
                    .orElse(ProviderAvailability.NOT_CONFIGURED);
            List<WorkflowState> workflowStates = states.stream()
                    .filter(state -> state.workflow().equals(workflow.key()))
                    .filter(state -> !(workflow.marketScoped()
                            && state.fixtureBacked()
                            && GLOBAL_DATASET.equals(state.datasetKey())))
                    .toList();
            if (!workflowStates.isEmpty()) {
                workflowStates.forEach(state -> result.add(status(
                        workflow,
                        state.datasetKey(),
                        providerId,
                        availability,
                        state,
                        repository.activeExecution(workflow, state.datasetKey()).orElse(null))));
            } else {
                String datasetKey = workflow.marketScoped()
                        ? defaultMarket == null ? "UNCONFIGURED" : defaultMarket.key()
                        : GLOBAL_DATASET;
                result.add(status(
                        workflow,
                        datasetKey,
                        providerId,
                        availability,
                        null,
                        "UNCONFIGURED".equals(datasetKey)
                                ? null : repository.activeExecution(workflow, datasetKey).orElse(null)));
            }
        }
        return List.copyOf(result);
    }

    public ExecutionView trigger(String workflowKey, MarketScopeRequest request) {
        SyncWorkflow workflow;
        try {
            workflow = SyncWorkflow.fromKey(workflowKey);
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("SYNC_WORKFLOW_INVALID",
                    "The requested synchronization workflow is not supported.");
        }
        MarketScope market = workflow.marketScoped()
                ? request == null ? defaultMarket : requestedMarket(request)
                : null;
        if (workflow.marketScoped() && market == null) {
            throw new InvalidRequestException("MARKET_SCOPE_REQUIRED",
                    "Configure a default market scope or provide region, ruleset and faction.");
        }
        return request(workflow, market, SyncTriggerType.MANUAL);
    }

    public Optional<ExecutionView> schedule(SyncWorkflow workflow, MarketScope market) {
        if (providers.provider(workflow).filter(
                provider -> provider.availability() == ProviderAvailability.READY).isEmpty()) {
            return Optional.empty();
        }
        String datasetKey = workflow.marketScoped() ? market.key() : GLOBAL_DATASET;
        if (repository.activeExecution(workflow, datasetKey).isPresent()) {
            return Optional.empty();
        }

        Optional<WorkflowState> state = repository.workflowState(workflow, datasetKey);
        Instant now = clock.instant();
        Instant dueAt = state.map(this::scheduledDueAt).orElse(Instant.MIN);
        if (dueAt.isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(request(workflow, market, SyncTriggerType.SCHEDULED));
    }

    public List<ExecutionView> executions(
            String workflowKey, String datasetKey, int limit, int offset) {
        validatePage(limit, offset);
        SyncWorkflow workflow = optionalWorkflow(workflowKey);
        return repository.recentExecutions(workflow, blankToNull(datasetKey), limit, offset)
                .stream().map(SyncService::view).toList();
    }

    public ExecutionView execution(UUID id) {
        return repository.execution(id)
                .map(SyncService::view)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "SYNC_EXECUTION_NOT_FOUND", "Synchronization run was not found."));
    }

    public List<ProviderAttemptView> attempts(int limit, int offset) {
        validatePage(limit, offset);
        return repository.recentProviderAttempts(limit, offset).stream()
                .map(SyncService::view)
                .toList();
    }

    public List<ProviderAttemptView> attempts(UUID executionId) {
        if (repository.execution(executionId).isEmpty()) {
            throw new ResourceNotFoundException(
                    "SYNC_EXECUTION_NOT_FOUND", "Synchronization run was not found.");
        }
        return repository.providerAttempts(executionId).stream()
                .map(SyncService::view)
                .toList();
    }

    public Instant nextScheduledAt() {
        return clock.instant().plus(scheduledInterval);
    }

    public Optional<MarketScope> defaultMarket() {
        return Optional.ofNullable(defaultMarket);
    }

    private ExecutionView request(
            SyncWorkflow workflow, MarketScope market, SyncTriggerType triggerType) {
        String datasetKey = workflow.marketScoped() ? market.key() : GLOBAL_DATASET;
        Optional<Execution> existing = repository.activeExecution(workflow, datasetKey);
        if (existing.isPresent()) {
            return view(existing.get());
        }

        Instant now = clock.instant();
        Optional<SyncProvider> provider = providers.provider(workflow);
        ProviderAvailability availability = provider.map(SyncProvider::availability)
                .orElse(ProviderAvailability.NOT_CONFIGURED);
        boolean ready = availability == ProviderAvailability.READY;
        SyncExecutionStatus status = ready ? SyncExecutionStatus.QUEUED : SyncExecutionStatus.BLOCKED;
        String failureCode = ready ? null : availabilityCode(availability);
        String failureReason = ready ? null : availabilityReason(availability);
        UUID id = UUID.randomUUID();
        Execution execution = new Execution(
                id,
                workflow,
                datasetKey,
                triggerType,
                provider.map(SyncProvider::providerId).orElse(null),
                UUID.randomUUID().toString(),
                status,
                ready ? "QUEUED" : "COMPLETE",
                null,
                null,
                now,
                now.plus(queueTimeout),
                retryPolicy.executionDeadlineFor(now),
                null,
                ready ? null : now,
                null,
                null,
                null,
                null,
                false,
                null,
                failureCode,
                failureReason,
                repository.successfulFingerprint(workflow, datasetKey).orElse(null),
                null);
        try {
            repository.createExecution(execution);
        } catch (DataIntegrityViolationException exception) {
            return repository.activeExecution(workflow, datasetKey)
                    .map(SyncService::view)
                    .orElseThrow(() -> exception);
        }
        return repository.execution(id).map(SyncService::view).orElseGet(() -> view(execution));
    }

    private Instant scheduledDueAt(WorkflowState state) {
        if (state.fixtureBacked()) {
            return Instant.MIN;
        }
        boolean rejectedByLocalPollLimit = "TK_MARKET_POLL_LIMIT".equals(state.failureCode());
        Instant basis = rejectedByLocalPollLimit && state.lastSuccessAt() != null
                ? state.lastSuccessAt()
                : state.lastAttemptAt() != null ? state.lastAttemptAt() : state.lastSuccessAt();
        Instant intervalDueAt = basis == null ? Instant.MIN : basis.plus(scheduledInterval);
        if (rejectedByLocalPollLimit && state.lastSuccessAt() == null
                && state.nextEligibleAt() != null) {
            intervalDueAt = state.nextEligibleAt();
        }
        Instant providerDueAt = state.nextEligibleAt();
        return providerDueAt != null && providerDueAt.isAfter(intervalDueAt)
                ? providerDueAt
                : intervalDueAt;
    }

    private static WorkflowStatus status(
            SyncWorkflow workflow,
            String datasetKey,
            String providerId,
            ProviderAvailability availability,
            WorkflowState state,
            Execution active) {
        boolean legacy = state != null && state.fixtureBacked();
        boolean recordedExecution = state != null && isRecordedExecutionState(state.status());
        String visibleStatus = active != null ? active.status().name()
                : legacy && !recordedExecution ? "LEGACY_UNVERIFIED"
                        : state == null ? "NOT_RUN" : state.status();
        return new WorkflowStatus(
                workflow.key(),
                datasetKey,
                providerId,
                availability.name(),
                visibleStatus,
                active == null ? null : active.phase(),
                active == null ? null : active.progressCurrent(),
                active == null ? null : active.progressTotal(),
                active == null ? null : active.id(),
                state == null || legacy && !recordedExecution ? null : state.lastAttemptAt(),
                state == null || legacy ? null : state.lastSuccessAt(),
                state == null || legacy ? null : state.observedAt(),
                state == null || legacy ? null : state.retrievedAt(),
                state == null || legacy ? null : state.publishedAt(),
                state == null || legacy ? null : state.nextEligibleAt(),
                state == null || legacy ? null : state.contentFingerprint(),
                !legacy && state != null && state.cached(),
                legacy && !recordedExecution
                        ? "Legacy fixture data is preserved but has not been verified by synchronization."
                        : state == null ? null : state.failureReason(),
                state == null || legacy ? null : state.coverage());
    }

    private static boolean isRecordedExecutionState(String status) {
        try {
            SyncExecutionStatus parsed = SyncExecutionStatus.valueOf(status);
            return parsed != SyncExecutionStatus.SUCCEEDED && parsed != SyncExecutionStatus.UNCHANGED;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static ExecutionView view(Execution execution) {
        return new ExecutionView(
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
                execution.queuedAt(),
                execution.startedAt(),
                execution.completedAt(),
                execution.nextAttemptAt(),
                execution.sourceObservedAt(),
                execution.retrievedAt(),
                execution.publishedAt(),
                execution.cached(),
                execution.failureCode(),
                execution.failureReason(),
                execution.coverage());
    }

    private static ProviderAttemptView view(ProviderAttempt attempt) {
        return new ProviderAttemptView(
                attempt.id(),
                attempt.executionId(),
                attempt.attemptNumber() == 0 ? null : attempt.attemptNumber(),
                attempt.workflow(),
                attempt.provider(),
                attempt.startedAt(),
                attempt.completedAt(),
                attempt.status(),
                attempt.retryAfterAt(),
                attempt.sourceObservedAt(),
                attempt.retrievedAt(),
                attempt.failureCode(),
                attempt.failureReason());
    }

    private static MarketScope requestedMarket(MarketScopeRequest request) {
        if (request == null || !nonBlank(request.region())
                || !nonBlank(request.ruleset()) || !nonBlank(request.faction())) {
            throw new InvalidRequestException("MARKET_SCOPE_REQUIRED",
                    "Region, ruleset and faction are required for market synchronization.");
        }
        try {
            return new MarketScope(
                    request.region().trim(), request.ruleset().trim(), request.faction().trim());
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("MARKET_SCOPE_INVALID",
                    "The market scope fields exceed their allowed size or contain invalid separators.");
        }
    }

    private static SyncWorkflow optionalWorkflow(String workflowKey) {
        if (!nonBlank(workflowKey)) {
            return null;
        }
        try {
            return SyncWorkflow.fromKey(workflowKey);
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("SYNC_WORKFLOW_INVALID",
                    "The requested synchronization workflow is not supported.");
        }
    }

    private static void validatePage(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new InvalidRequestException("SYNC_PAGE_INVALID",
                    "Synchronization history pages must use a limit from 1 to 100 and a non-negative offset.");
        }
    }

    private static String availabilityCode(ProviderAvailability availability) {
        return switch (availability) {
            case NOT_CONFIGURED -> "PROVIDER_NOT_CONFIGURED";
            case UNAVAILABLE -> "PROVIDER_UNAVAILABLE";
            case UNAUTHORIZED -> "PROVIDER_UNAUTHORIZED";
            case READY -> throw new IllegalArgumentException("Ready providers are not blocked.");
        };
    }

    private static String availabilityReason(ProviderAvailability availability) {
        return switch (availability) {
            case NOT_CONFIGURED -> "No provider is configured for this workflow.";
            case UNAVAILABLE -> "The configured provider is currently unavailable.";
            case UNAUTHORIZED -> "The provider rejected the configured authorization.";
            case READY -> throw new IllegalArgumentException("Ready providers are not blocked.");
        };
    }

    private static boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return nonBlank(value) ? value : null;
    }
}
