package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.DeterministicSyncProvider;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import com.wowcompanion.synchronization.persistence.SyncRepository.WorkflowState;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.provider.SyncProvider;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;
import java.util.concurrent.atomic.AtomicInteger;

class SyncExecutionWorkerTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void runsMaintenanceAfterSuccessfulPublication() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        SyncMaintenance maintenance = mock(SyncMaintenance.class);
        UUID id = UUID.randomUUID();
        when(repository.markRunning(id, NOW)).thenReturn(true);
        when(repository.execution(id)).thenReturn(Optional.of(
                execution(id, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600))));
        when(repository.nextAttemptNumber(id)).thenReturn(1);
        var provider = new DeterministicSyncProvider(
                SyncWorkflow.CATALOG, SyncExecutionWorkerTest::catalogBatch);
        var worker = new SyncExecutionWorker(repository, new SyncProviderRegistry(List.of(provider)),
                new NormalizedBatchValidator(100000, 33554432), publication,
                new SyncRetryPolicy(4, 24, 1_000, 60_000),
                mock(MarketCurrentPublicationPort.class), mock(ProfessionReferencePublication.class),
                CLOCK, mock(SyncMetrics.class), maintenance, 15);

        worker.execute(id);

        verify(publication).publishCatalog(eq(id), any(), any(), any());
        verify(maintenance).afterSuccess();
    }

    @Test
    void persistsProviderRetryWaitNoEarlierThanRetryAfter() {
        Instant retryAfter = NOW.plusSeconds(300);
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution execution = execution(
                executionId, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600));
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        DeterministicSyncProvider provider = new DeterministicSyncProvider(
                SyncWorkflow.CATALOG,
                () -> {
                    throw new SyncProviderException(
                            FailureClassification.RATE_LIMITED, "HTTP_429", retryAfter);
                });
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        ArgumentCaptor<Instant> nextAttempt = ArgumentCaptor.forClass(Instant.class);
        verify(repository).setRetryWait(
                eq(executionId), eq(NOW), nextAttempt.capture(), eq("HTTP_429"), any());
        assertFalse(nextAttempt.getValue().isBefore(retryAfter));
        verify(publication, never()).publishCatalog(any(), any(), any(), any());
    }

    @Test
    void doesNotScheduleRetryForForeverDbTransportFailure() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution execution = execution(
                executionId, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600));
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        AtomicInteger fetchCount = new AtomicInteger();
        SyncProvider provider = new SyncProvider() {
            @Override
            public String providerId() {
                return "FOREVERDB";
            }

            @Override
            public SyncWorkflow workflow() {
                return SyncWorkflow.CATALOG;
            }

            @Override
            public ProviderAvailability availability() {
                return ProviderAvailability.READY;
            }

            @Override
            public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
                fetchCount.incrementAndGet();
                throw new SyncProviderException(
                        FailureClassification.TRANSIENT, "FOREVERDB_TRANSPORT_FAILED", null);
            }
        };
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        assertEquals(1, fetchCount.get());
        verify(repository).finishExecution(
                executionId,
                SyncExecutionStatus.FAILED_PERMANENT,
                NOW,
                "FOREVERDB_TRANSPORT_FAILED",
                "Automatic retries are disabled for ForeverDB requests.");
        verify(repository, never()).setRetryWait(
                eq(executionId), any(), any(), any(), any());
    }

    @Test
    void recordsTkRetryAfterWithoutRetryingOrLosingTheNextEligibleTime() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Instant retryAfter = NOW.plusSeconds(3600);
        Execution execution = execution(
                executionId, SyncWorkflow.CURRENT_MARKET, "US|Normal|Alliance",
                NOW.plusSeconds(24 * 3600), "TK");
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        AtomicInteger fetchCount = new AtomicInteger();
        SyncProvider provider = new SyncProvider() {
            @Override
            public String providerId() {
                return "TK";
            }

            @Override
            public SyncWorkflow workflow() {
                return SyncWorkflow.CURRENT_MARKET;
            }

            @Override
            public ProviderAvailability availability() {
                return ProviderAvailability.READY;
            }

            @Override
            public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
                fetchCount.incrementAndGet();
                throw new SyncProviderException(
                        FailureClassification.RATE_LIMITED, "TK_MARKET_POLL_LIMIT", retryAfter);
            }
        };
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        assertEquals(1, fetchCount.get());
        verify(repository).finishExecution(
                executionId,
                SyncExecutionStatus.DEFERRED_RATE_LIMIT,
                NOW,
                "TK_MARKET_POLL_LIMIT",
                "The provider rate limit prevented synchronization.",
                retryAfter);
        verify(repository, never()).setRetryWait(
                eq(executionId), any(), any(), any(), any());
    }

    @Test
    void rejectsOlderMarketObservationWithoutCallingPublication() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        String marketKey = "US|Normal|Alliance";
        Execution execution = execution(
                executionId, SyncWorkflow.CURRENT_MARKET, marketKey, NOW.plusSeconds(3600));
        Instant newerObservation = NOW.plusSeconds(60);
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        when(repository.workflowState(SyncWorkflow.CURRENT_MARKET, marketKey))
                .thenReturn(Optional.of(new WorkflowState(
                        SyncWorkflow.CURRENT_MARKET.key(),
                        marketKey,
                        "SUCCEEDED",
                        NOW,
                        NOW,
                        newerObservation,
                        NOW,
                        NOW,
                        null,
                        null,
                        "previous-fingerprint",
                        false,
                        false)));
        DeterministicSyncProvider provider = new DeterministicSyncProvider(
                SyncWorkflow.CURRENT_MARKET, SyncExecutionWorkerTest::currentMarketBatch);
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        verify(repository).finishSuperseded(
                eq(executionId), eq(NOW), any());
        verify(publication, never()).publishCurrentMarket(
                any(), any(), any(), any());
        verify(market, times(1)).discardStaging(executionId);
    }

    @Test
    void retriesTransientDatabaseResourceFailures() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution execution = execution(
                executionId, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600));
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        doThrow(new DataAccessResourceFailureException("database temporarily unavailable"))
                .when(publication).publishCatalog(any(), any(), any(), any());
        DeterministicSyncProvider provider = new DeterministicSyncProvider(
                SyncWorkflow.CATALOG, SyncExecutionWorkerTest::catalogBatch);
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        verify(repository).setRetryWait(
                eq(executionId), eq(NOW), any(), eq("DATABASE_TEMPORARILY_UNAVAILABLE"), any());
        verify(repository, never()).finishExecution(
                eq(executionId), eq(SyncExecutionStatus.FAILED_PERMANENT), any(), any(), any());
    }

    @Test
    void doesNotRefetchForeverDbAfterTransientPublicationFailure() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution execution = execution(
                executionId, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600), "FOREVERDB");
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        doThrow(new DataAccessResourceFailureException("database temporarily unavailable"))
                .when(publication).publishCatalog(any(), any(), any(), any());
        SyncProvider provider = new SyncProvider() {
            @Override
            public String providerId() {
                return "FOREVERDB";
            }

            @Override
            public SyncWorkflow workflow() {
                return SyncWorkflow.CATALOG;
            }

            @Override
            public ProviderAvailability availability() {
                return ProviderAvailability.READY;
            }

            @Override
            public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
                return new NormalizedBatch.CatalogBatch(
                        "FOREVERDB", "ForeverDB.net", null, NOW.minusSeconds(10),
                        true, false, List.of(new CatalogPublication.Item(
                                null, "100", "Synthetic Item", null,
                                "UNVERIFIED", "ForeverDB.net", false, List.of())));
            }
        };
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        verify(repository).finishExecution(
                executionId, SyncExecutionStatus.FAILED_PERMANENT, NOW,
                "DATABASE_TEMPORARILY_UNAVAILABLE",
                "Automatic retries are disabled for ForeverDB requests.");
        verify(repository, never()).setRetryWait(eq(executionId), any(), any(), any(), any());
    }

    @Test
    void doesNotRetryPermanentDatabaseIntegrityFailures() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncPublicationCoordinator publication = mock(SyncPublicationCoordinator.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution execution = execution(
                executionId, SyncWorkflow.CATALOG, "GLOBAL", NOW.plusSeconds(3600));
        when(repository.markRunning(executionId, NOW)).thenReturn(true);
        when(repository.execution(executionId)).thenReturn(Optional.of(execution));
        when(repository.nextAttemptNumber(executionId)).thenReturn(1);
        doThrow(new DataIntegrityViolationException("permanent constraint violation"))
                .when(publication).publishCatalog(any(), any(), any(), any());
        DeterministicSyncProvider provider = new DeterministicSyncProvider(
                SyncWorkflow.CATALOG, SyncExecutionWorkerTest::catalogBatch);
        SyncExecutionWorker worker = worker(repository, provider, publication, market, reference);

        worker.execute(executionId);

        verify(repository).finishExecution(
                eq(executionId),
                eq(SyncExecutionStatus.FAILED_PERMANENT),
                eq(NOW),
                eq("DATABASE_OPERATION_FAILED"),
                eq("The operation failed and will not be retried."));
        verify(repository, never()).setRetryWait(
                eq(executionId), any(), any(), any(), any());
    }

    private static SyncExecutionWorker worker(
            SyncRepository repository,
            SyncProvider provider,
            SyncPublicationCoordinator publication,
            MarketCurrentPublicationPort market,
            ProfessionReferencePublication reference) {
        return new SyncExecutionWorker(
                repository,
                new SyncProviderRegistry(List.of(provider)),
                new NormalizedBatchValidator(100000, 33554432),
                publication,
                new SyncRetryPolicy(4, 24, 1_000, 60_000),
                market,
                reference,
                CLOCK,
                mock(SyncMetrics.class),
                mock(SyncMaintenance.class),
                15);
    }

    private static NormalizedBatch currentMarketBatch() {
        Instant observedAt = NOW.minusSeconds(30);
        return new NormalizedBatch.CurrentMarketBatch(
                "deterministic-test-provider",
                "test-source",
                observedAt,
                NOW.minusSeconds(10),
                true,
                false,
                new MarketIdentity("US", "Normal", "Alliance"),
                true,
                false,
                List.of(new NormalizedBatch.MarketListing(
                        2770, "listing-1", 100, 4L, null, "test-source")),
                List.of());
    }

    private static NormalizedBatch catalogBatch() {
        return new NormalizedBatch.CatalogBatch(
                "deterministic-test-provider",
                "test-source",
                NOW.minusSeconds(30),
                NOW.minusSeconds(10),
                true,
                false,
                List.of(new CatalogPublication.Item(
                        2770, "test-item", "Deterministic Test Item", 0L, "UNVERIFIED", "test-source")));
    }

    private static Execution execution(
            UUID id, SyncWorkflow workflow, String datasetKey, Instant deadline) {
        return execution(id, workflow, datasetKey, deadline, "deterministic-test-provider");
    }

    private static Execution execution(
            UUID id, SyncWorkflow workflow, String datasetKey, Instant deadline, String provider) {
        return new Execution(
                id,
                workflow,
                datasetKey,
                SyncTriggerType.MANUAL,
                provider,
                "correlation-id",
                SyncExecutionStatus.RUNNING,
                "FETCHING",
                null,
                null,
                NOW.minusSeconds(5),
                NOW.plusSeconds(300),
                deadline,
                NOW,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null);
    }
}
