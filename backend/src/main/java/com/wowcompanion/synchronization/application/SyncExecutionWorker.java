package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketPublicationException;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.NormalizedBatchFingerprint;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncPhase;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import com.wowcompanion.synchronization.persistence.SyncRepository.WorkflowState;
import com.wowcompanion.synchronization.provider.SyncProvider;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;

@Component
public class SyncExecutionWorker {
    private static final Logger LOGGER = LoggerFactory.getLogger(SyncExecutionWorker.class);
    private static final int MARKET_STAGE_BATCH_SIZE = 500;

    private final SyncRepository repository;
    private final SyncProviderRegistry providers;
    private final NormalizedBatchValidator validator;
    private final SyncPublicationCoordinator publication;
    private final SyncRetryPolicy retryPolicy;
    private final MarketCurrentPublicationPort currentMarket;
    private final ProfessionReferencePublication referencePublication;
    private final Clock clock;
    private final Duration marketInterval;
    private final SyncMetrics metrics;
    private final SyncMaintenance maintenance;

    public SyncExecutionWorker(
            SyncRepository repository,
            SyncProviderRegistry providers,
            NormalizedBatchValidator validator,
            SyncPublicationCoordinator publication,
            SyncRetryPolicy retryPolicy,
            MarketCurrentPublicationPort currentMarket,
            ProfessionReferencePublication referencePublication,
            Clock clock,
            SyncMetrics metrics,
            SyncMaintenance maintenance,
            @Value("${app.synchronization.market-publication-interval-minutes:60}")
                    long marketIntervalMinutes) {
        if (marketIntervalMinutes < 1) {
            throw new IllegalArgumentException("Market publication interval must be positive.");
        }
        this.repository = repository;
        this.providers = providers;
        this.validator = validator;
        this.publication = publication;
        this.retryPolicy = retryPolicy;
        this.currentMarket = currentMarket;
        this.referencePublication = referencePublication;
        this.clock = clock;
        this.metrics = metrics;
        this.maintenance = maintenance;
        this.marketInterval = Duration.ofMinutes(marketIntervalMinutes);
    }

    public void execute(UUID executionId) {
        Instant startedAt = clock.instant();
        if (!repository.markRunning(executionId, startedAt)) {
            return;
        }
        Execution execution = repository.execution(executionId)
                .orElseThrow(() -> new IllegalStateException("Synchronization execution disappeared."));
        clearStagingForAttempt(execution);
        LOGGER.info(
                "Synchronization execution {} ({}) started for workflow {}.",
                execution.id(),
                execution.correlationId(),
                execution.workflow().key());
        SyncProvider provider = providers.provider(execution.workflow()).orElse(null);
        if (provider == null || provider.availability() != ProviderAvailability.READY) {
            ProviderAvailability availability = provider == null
                    ? ProviderAvailability.NOT_CONFIGURED
                    : provider.availability();
            repository.finishExecution(
                    executionId,
                    SyncExecutionStatus.BLOCKED,
                    clock.instant(),
                    availabilityCode(availability),
                    availabilityReason(availability));
            return;
        }

        int attemptNumber = 0;
        NormalizedBatch fetchedBatch = null;
        boolean providerAttemptStarted = false;
        boolean providerAttemptFinished = false;
        try {
            attemptNumber = repository.nextAttemptNumber(executionId);
            repository.startProviderAttempt(
                    executionId, attemptNumber, provider.providerId(), startedAt);
            providerAttemptStarted = true;
            String marketKey = execution.workflow().marketScoped()
                    ? execution.datasetKey()
                    : null;
            SyncRequest request = new SyncRequest(
                    execution.datasetKey(),
                    marketKey,
                    execution.id().toString(),
                    execution.correlationId());
            SyncRequestContext progressContext = new SyncRequestContext(
                    executionId, execution.correlationId());
            fetchedBatch = provider.fetch(
                    request,
                    (phase, current, total) ->
                            reportProgress(progressContext, phase, current, total));

            repository.updateProgress(executionId, SyncPhase.VALIDATING.name(), null, null);
            NormalizedBatch batch = validator.validate(
                    execution.workflow(), provider.providerId(), request, fetchedBatch, clock.instant());
            repository.finishProviderAttempt(
                    executionId,
                    attemptNumber,
                    clock.instant(),
                    "SUCCEEDED",
                    null,
                    batch.sourceObservedAt(),
                    batch.retrievedAt(),
                    null,
                    null);
            providerAttemptFinished = true;
            metrics.recordProviderAttempt(
                    execution.workflow(), "SUCCEEDED", Duration.between(startedAt, clock.instant()));

            WorkflowState previous = repository.workflowState(
                    execution.workflow(), execution.datasetKey()).orElse(null);
            if (previous != null && batch.sourceObservedAt() != null
                    && previous.observedAt() != null
                    && batch.sourceObservedAt().isBefore(previous.observedAt())) {
                repository.finishSuperseded(
                        executionId,
                        clock.instant(),
                        "The provider response was older than the currently published observation.");
                return;
            }

            String fingerprint = NormalizedBatchFingerprint.of(batch);
            Instant nextEligibleAt = nextEligibleAt(execution.workflow());
            if (previous != null
                    && fingerprint.equals(previous.contentFingerprint())
                    && !(batch instanceof NormalizedBatch.CurrentMarketBatch)) {
                repository.finishUnchanged(
                        executionId,
                        batch.sourceObservedAt(),
                        batch.retrievedAt(),
                        clock.instant(),
                        fingerprint,
                        batch.cached(),
                        nextEligibleAt);
                LOGGER.info(
                        "Synchronization execution {} ({}) completed without publication because content was unchanged.",
                        executionId,
                        execution.correlationId());
                maintenance.afterSuccess();
                return;
            }

            boolean published = publish(execution, batch, fingerprint, nextEligibleAt, provider);
            LOGGER.info(
                    "Synchronization execution {} ({}) completed for workflow {} with publication={}.",
                    executionId,
                    execution.correlationId(),
                    execution.workflow().key(),
                    published);
            maintenance.afterSuccess();
        } catch (SyncProviderException exception) {
            finishAttemptFailure(
                    execution,
                    executionId,
                    attemptNumber,
                    exception,
                    fetchedBatch,
                    startedAt,
                    providerAttemptStarted,
                    providerAttemptFinished);
            handleFailure(execution, attemptNumber, exception);
            LOGGER.warn(
                    "Synchronization execution {} ({}) handled provider failure code {}.",
                    executionId,
                    execution.correlationId(),
                    safeCode(exception.code()));
        } catch (MarketPublicationException exception) {
            if (exception.isOutOfOrder()) {
                repository.finishSuperseded(
                        executionId,
                        clock.instant(),
                        "The current market observation is older than the published generation.");
            } else {
                repository.finishExecution(
                        executionId,
                        SyncExecutionStatus.FAILED_PERMANENT,
                        clock.instant(),
                        "MARKET_OBSERVATION_CONFLICT",
                        "The provider returned conflicting data for an existing observation.");
            }
        } catch (DataAccessException exception) {
            boolean retryable = isRetryableDatabaseFailure(exception);
            FailureClassification classification = retryable
                    ? FailureClassification.TRANSIENT
                    : FailureClassification.PERMANENT;
            String failureCode = retryable
                    ? "DATABASE_TEMPORARILY_UNAVAILABLE"
                    : "DATABASE_OPERATION_FAILED";
            LOGGER.error(
                    "Synchronization {} ({}) encountered a {} database failure of type {}.",
                    executionId,
                    execution.correlationId(),
                    retryable ? "retryable" : "non-retryable",
                    exception.getClass().getSimpleName());
            SyncProviderException databaseFailure = new SyncProviderException(
                    classification, failureCode, null);
            finishAttemptFailure(
                    execution,
                    executionId,
                    attemptNumber,
                    databaseFailure,
                    fetchedBatch,
                    startedAt,
                    providerAttemptStarted,
                    providerAttemptFinished);
            handleFailure(execution, attemptNumber, databaseFailure);
        } catch (RuntimeException exception) {
            LOGGER.error(
                    "Synchronization {} ({}) failed with {}.",
                    executionId,
                    execution.correlationId(),
                    exception.getClass().getSimpleName());
            if (providerAttemptStarted && !providerAttemptFinished) {
                Instant completedAt = clock.instant();
                repository.finishProviderAttempt(
                        executionId,
                        attemptNumber,
                        completedAt,
                        "FAILED",
                        null,
                        fetchedBatch == null ? null : fetchedBatch.sourceObservedAt(),
                        fetchedBatch == null ? null : fetchedBatch.retrievedAt(),
                        "SYNC_INTERNAL_FAILURE",
                        "Synchronization failed unexpectedly; inspect server diagnostics.");
                metrics.recordProviderAttempt(
                        execution.workflow(), "FAILED", Duration.between(startedAt, completedAt));
            }
            repository.finishExecution(
                    executionId,
                    SyncExecutionStatus.FAILED_PERMANENT,
                    clock.instant(),
                    "SYNC_INTERNAL_FAILURE",
                    "Synchronization failed unexpectedly; inspect server diagnostics.");
        }
    }

    private boolean publish(
            Execution execution,
            NormalizedBatch batch,
            String fingerprint,
            Instant nextEligibleAt,
            SyncProvider provider) {
        if (batch instanceof NormalizedBatch.CatalogBatch catalog) {
            publication.publishCatalog(execution.id(), catalog, fingerprint, nextEligibleAt);
            return true;
        } else if (batch instanceof NormalizedBatch.ProfessionReferenceBatch reference) {
            if (!reference.incompleteScopes().isEmpty()) {
                LOGGER.warn(
                        "Synchronization execution {} ({}) is publishing completed profession scopes while preserving incomplete scopes {}.",
                        execution.id(),
                        execution.correlationId(),
                        reference.incompleteScopes());
            }
            stageProfessionReference(execution, reference);
            publication.publishProfessionReference(
                    execution.id(), reference, fingerprint, nextEligibleAt);
            return true;
        } else if (batch instanceof NormalizedBatch.CurrentMarketBatch current) {
            stageCurrentMarket(execution, current);
            return publication.publishCurrentMarket(
                    execution.id(), current, fingerprint, nextEligibleAt).published();
        } else if (batch instanceof NormalizedBatch.HistoricalMarketBatch history) {
            int retentionDays = provider.maximumHistoricalRetentionDays();
            if (retentionDays < 1 || retentionDays > 7) {
                throw new SyncProviderException(
                        FailureClassification.INVALID_DATA,
                        "HISTORICAL_RETENTION_POLICY_INVALID",
                        null);
            }
            Instant retainFrom = clock.instant().minus(Duration.ofDays(retentionDays));
            if (history.observations().stream()
                    .noneMatch(observation -> !observation.observedAt().isBefore(retainFrom))) {
                throw new SyncProviderException(
                        FailureClassification.INVALID_DATA,
                        "HISTORICAL_BATCH_OUTSIDE_RETENTION",
                        null);
            }
            publication.publishHistoricalMarket(
                    execution.id(),
                    history,
                    fingerprint,
                    retainFrom,
                    nextEligibleAt);
            return true;
        } else {
            throw new IllegalStateException("Unsupported normalized synchronization batch.");
        }
    }

    private void stageProfessionReference(
            Execution execution, NormalizedBatch.ProfessionReferenceBatch batch) {
        List<ProfessionReferencePublication.Entry> entries = batch.records().stream()
                .map(item -> new ProfessionReferencePublication.Entry(
                        item.profession(),
                        item.subjectType(),
                        item.subjectKey(),
                        item.displayName(),
                        item.minimumSkill(),
                        item.rankCap(),
                        item.verificationStatus(),
                        item.provenance(),
                        item.contextKey(),
                        item.eligibilityStatus(),
                        item.sources()))
                .toList();
        for (int start = 0; start < entries.size(); start += MARKET_STAGE_BATCH_SIZE) {
            int end = Math.min(start + MARKET_STAGE_BATCH_SIZE, entries.size());
            referencePublication.stage(
                    execution.id(),
                    batch.provider(),
                    batch.sourceObservedAt(),
                    batch.retrievedAt(),
                    entries.subList(start, end));
            repository.updateProgress(
                    execution.id(),
                    SyncPhase.STAGING.name(),
                    (long) end,
                    (long) entries.size());
        }
        repository.updateProgress(execution.id(), SyncPhase.PUBLISHING.name(), null, null);
    }

    private void stageCurrentMarket(
            Execution execution, NormalizedBatch.CurrentMarketBatch batch) {
        MarketScope market = new MarketScope(
                batch.market().region(), batch.market().ruleset(), batch.market().faction());
        List<MarketCurrentPublicationPort.Listing> listings = batch.listings().stream()
                .map(item -> new MarketCurrentPublicationPort.Listing(
                        item.canonicalItemId(),
                        batch.provider(),
                        item.providerListingId(),
                        item.unitPriceCopper(),
                        item.availableQuantity(),
                        item.timeLeft(),
                        item.provenance()))
                .toList();
        for (int start = 0; start < listings.size(); start += MARKET_STAGE_BATCH_SIZE) {
            int end = Math.min(start + MARKET_STAGE_BATCH_SIZE, listings.size());
            currentMarket.stageListings(
                    execution.id(), market, listings.subList(start, end));
            repository.updateProgress(
                    execution.id(),
                    SyncPhase.STAGING.name(),
                    (long) end,
                    (long) listings.size());
        }
        List<MarketCurrentPublicationPort.ItemAggregate> aggregates = batch.aggregates().stream()
                .map(item -> new MarketCurrentPublicationPort.ItemAggregate(
                        item.canonicalItemId(),
                        item.minimumUnitPriceCopper(),
                        item.listingWeightedMedianCopper(),
                        item.quantityWeightedMedianCopper(),
                        item.verifiedMaximumUnitPriceCopper(),
                        item.listingCount(),
                        item.totalSupply(),
                        item.supplyComplete(),
                        item.itemCoverageComplete(),
                        item.medianMethod(),
                        item.provenance()))
                .toList();
        for (int start = 0; start < aggregates.size(); start += MARKET_STAGE_BATCH_SIZE) {
            int end = Math.min(start + MARKET_STAGE_BATCH_SIZE, aggregates.size());
            currentMarket.stageAggregates(
                    execution.id(), market, batch.sourceObservedAt(),
                    aggregates.subList(start, end));
            repository.updateProgress(
                    execution.id(),
                    SyncPhase.STAGING.name(),
                    (long) end,
                    (long) aggregates.size());
        }
        repository.updateProgress(execution.id(), SyncPhase.PUBLISHING.name(), null, null);
    }

    private void reportProgress(
            SyncRequestContext context, String phase, Long current, Long total) {
        SyncPhase parsedPhase;
        try {
            parsedPhase = SyncPhase.valueOf(phase);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Provider reported an unsupported synchronization phase.");
        }
        if (parsedPhase != SyncPhase.FETCHING
                && parsedPhase != SyncPhase.NORMALIZING
                && parsedPhase != SyncPhase.VALIDATING) {
            throw new IllegalArgumentException("Provider reported a phase it does not own.");
        }
        if (current != null && current < 0 || total != null && total < 0
                || current != null && total != null && current > total) {
            throw new IllegalArgumentException("Provider reported invalid synchronization progress.");
        }
        repository.updateProgress(context.executionId(), parsedPhase.name(), current, total);
    }

    private void finishAttemptFailure(
            Execution execution,
            UUID executionId,
            int attemptNumber,
            SyncProviderException exception,
            NormalizedBatch batch,
            Instant attemptStartedAt,
            boolean attemptStarted,
            boolean alreadyFinished) {
        if (!attemptStarted || alreadyFinished) {
            return;
        }
        Instant now = clock.instant();
        repository.finishProviderAttempt(
                executionId,
                attemptNumber,
                now,
                attemptStatus(exception.classification()),
                exception.retryAfter(),
                batch == null ? null : batch.sourceObservedAt(),
                batch == null ? now : batch.retrievedAt(),
                safeCode(exception.code()),
                SyncRetryPolicy.safeReason(exception.classification()));
        metrics.recordProviderAttempt(
                execution.workflow(),
                attemptStatus(exception.classification()),
                Duration.between(attemptStartedAt, now));
    }

    private void handleFailure(
            Execution execution, int attemptNumber, SyncProviderException exception) {
        Instant now = clock.instant();
        SyncRetryPolicy.Decision decision = retryPolicy.decide(
                exception, attemptNumber, now, execution.executionDeadlineAt());
        if (decision.retry() && ("FOREVERDB".equals(execution.provider())
                || "TK".equals(execution.provider()))) {
            finishTerminalFailure(
                    execution.id(),
                    SyncExecutionStatus.FAILED_PERMANENT,
                    now,
                    decision.failureCode(),
                    "FOREVERDB".equals(execution.provider())
                            ? "Automatic retries are disabled for ForeverDB requests."
                            : "Automatic retries are disabled for TK requests.",
                    exception.retryAfter());
        } else if (decision.retry()) {
            repository.setRetryWait(
                    execution.id(),
                    now,
                    decision.nextAttemptAt(),
                    decision.failureCode(),
                    decision.safeFailureReason());
        } else {
            finishTerminalFailure(
                    execution.id(),
                    decision.terminalStatus(),
                    now,
                    decision.failureCode(),
                    decision.safeFailureReason(),
                    exception.retryAfter());
        }
    }

    private void finishTerminalFailure(
            UUID executionId,
            SyncExecutionStatus status,
            Instant completedAt,
            String failureCode,
            String failureReason,
            Instant nextEligibleAt) {
        if (nextEligibleAt == null) {
            repository.finishExecution(
                    executionId, status, completedAt, failureCode, failureReason);
        } else {
            repository.finishExecution(
                    executionId, status, completedAt, failureCode, failureReason, nextEligibleAt);
        }
    }

    private void clearStagingForAttempt(Execution execution) {
        if (execution.workflow() == SyncWorkflow.CURRENT_MARKET) {
            currentMarket.discardStaging(execution.id());
        } else if (execution.workflow() == SyncWorkflow.PROFESSION_REFERENCE) {
            referencePublication.discardStaging(execution.id());
        }
    }

    private Instant nextEligibleAt(SyncWorkflow workflow) {
        return clock.instant().plus(workflow.marketScoped()
                ? marketInterval
                : Duration.ofHours(24));
    }

    private static String attemptStatus(FailureClassification classification) {
        return switch (classification) {
            case RATE_LIMITED -> "RATE_LIMITED";
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case INVALID_DATA -> "INVALID_DATA";
            default -> "FAILED";
        };
    }

    private static String availabilityCode(ProviderAvailability availability) {
        return switch (availability) {
            case NOT_CONFIGURED -> "PROVIDER_NOT_CONFIGURED";
            case UNAVAILABLE -> "PROVIDER_UNAVAILABLE";
            case UNAUTHORIZED -> "PROVIDER_UNAUTHORIZED";
            case READY -> "PROVIDER_NOT_READY";
        };
    }

    private static String availabilityReason(ProviderAvailability availability) {
        return switch (availability) {
            case NOT_CONFIGURED -> "No provider is configured for this workflow.";
            case UNAVAILABLE -> "The configured provider is currently unavailable.";
            case UNAUTHORIZED -> "The provider rejected the configured authorization.";
            case READY -> "The provider is not ready to synchronize.";
        };
    }

    private static String safeCode(String code) {
        return code != null && code.matches("[A-Z0-9_]{1,64}") ? code : "PROVIDER_FAILURE";
    }

    private record SyncRequestContext(UUID executionId, String correlationId) {}

    private static boolean isRetryableDatabaseFailure(DataAccessException exception) {
        return exception instanceof TransientDataAccessException
                || exception instanceof RecoverableDataAccessException
                || exception instanceof DataAccessResourceFailureException;
    }
}
