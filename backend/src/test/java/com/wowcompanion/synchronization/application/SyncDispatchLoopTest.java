package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SyncDispatchLoopTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void retriesRejectedQueueSubmissionAndRunsDurableWorkOffTheDispatchThread()
            throws InterruptedException {
        SyncRepository repository = mock(SyncRepository.class);
        SyncExecutionWorker worker = mock(SyncExecutionWorker.class);
        SyncService service = mock(SyncService.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        Execution interrupted = execution(SyncExecutionStatus.INTERRUPTED, "US|Normal|Alliance");
        Execution queued = execution(SyncExecutionStatus.QUEUED, "GLOBAL");
        when(repository.interruptRunning(NOW)).thenReturn(List.of(interrupted));
        AtomicInteger cleanupScans = new AtomicInteger();
        when(repository.pendingStagingCleanup(anyInt())).thenAnswer(invocation ->
                cleanupScans.getAndIncrement() == 0 ? List.of(interrupted) : List.of());
        AtomicInteger queueScans = new AtomicInteger();
        when(repository.queuedExecutions(any(Instant.class), eq(2)))
                .thenAnswer(invocation -> queueScans.getAndIncrement() < 2
                        ? List.of(queued)
                        : List.of());

        ExecutorService workerExecutor = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "sync-worker-test"));
        AtomicInteger submissions = new AtomicInteger();
        Executor executor = task -> {
            if (submissions.getAndIncrement() == 0) {
                throw new RejectedExecutionException("test capacity rejection");
            }
            workerExecutor.execute(task);
        };
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<String> workerThread = new AtomicReference<>();
        doAnswer(invocation -> {
            workerThread.set(Thread.currentThread().getName());
            completed.countDown();
            return null;
        }).when(worker).execute(queued.id());

        SyncDispatchLoop loop = new SyncDispatchLoop(
                repository, worker, service, executor, market, reference, CLOCK, 1, false);
        try {
            loop.start();
            assertTrue(completed.await(5, TimeUnit.SECONDS));
            assertTrue(workerThread.get().startsWith("sync-worker-test"));
            verify(repository).recordDispatchRejected(queued.id());
            verify(worker, times(1)).execute(queued.id());
            verify(market).discardStaging(interrupted.id());
            verifyNoInteractions(service);
        } finally {
            loop.stop();
            workerExecutor.shutdownNow();
        }
    }

    @Test
    void automaticSchedulingPropertyDefaultsToDisabled() {
        Value schedulingDefault = SyncDispatchLoop.class.getConstructors()[0]
                .getParameters()[8]
                .getAnnotation(Value.class);

        assertEquals("${app.synchronization.scheduling.enabled:false}", schedulingDefault.value());
    }

    @Test
    void automaticSchedulingRequiresExplicitEnablement() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncExecutionWorker worker = mock(SyncExecutionWorker.class);
        SyncService service = mock(SyncService.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        var scope = new com.wowcompanion.market.application.MarketScope("US", "Normal", "Alliance");
        when(service.defaultMarket()).thenReturn(java.util.Optional.of(scope));
        var disabled = new SyncDispatchLoop(
                repository, worker, service, Runnable::run, market, reference, CLOCK, 1, false);
        disabled.tick();
        verifyNoInteractions(service);
        var enabled = new SyncDispatchLoop(
                repository, worker, service, Runnable::run, market, reference, CLOCK, 1, true);
        enabled.tick();
        verify(service).schedule(SyncWorkflow.CURRENT_MARKET, scope);
        verify(service, never()).schedule(SyncWorkflow.HISTORICAL_MARKET, scope);
        verify(service, never()).schedule(SyncWorkflow.CATALOG, null);
        verify(service, never()).schedule(SyncWorkflow.PROFESSION_REFERENCE, null);
    }

    @Test
    void recoversWorkerAfterFinalizationOutageAndRetriesFailedStagingCleanup() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncExecutionWorker worker = mock(SyncExecutionWorker.class);
        SyncService service = mock(SyncService.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution queued = execution(
                executionId, SyncExecutionStatus.QUEUED, "US|Normal|Alliance");
        Execution running = execution(
                executionId, SyncExecutionStatus.RUNNING, "US|Normal|Alliance");
        Execution interrupted = execution(
                executionId, SyncExecutionStatus.INTERRUPTED, "US|Normal|Alliance");
        when(repository.queuedExecutions(any(Instant.class), eq(2)))
                .thenReturn(List.of(queued), List.of());
        when(repository.runningExecutions(anyInt()))
                .thenReturn(List.of(), List.of(running), List.of());
        when(repository.execution(queued.id())).thenReturn(java.util.Optional.of(running));
        when(repository.interruptRunning(queued.id(), NOW)).thenReturn(true);
        doAnswer(invocation -> {
            throw new DataAccessResourceFailureException("database temporarily unavailable");
        }).when(repository).finishExecution(
                eq(queued.id()),
                eq(SyncExecutionStatus.FAILED_PERMANENT),
                any(Instant.class),
                eq("SYNC_WORKER_FAILURE"),
                any());
        AtomicInteger cleanupScans = new AtomicInteger();
        when(repository.pendingStagingCleanup(anyInt())).thenAnswer(invocation ->
                cleanupScans.getAndIncrement() < 2 ? List.of() : List.of(interrupted));
        AtomicInteger cleanupAttempts = new AtomicInteger();
        doAnswer(invocation -> {
            if (cleanupAttempts.getAndIncrement() == 0) {
                throw new DataAccessResourceFailureException("temporary cleanup outage");
            }
            return null;
        }).when(market).discardStaging(queued.id());
        doAnswer(invocation -> {
            throw new IllegalStateException("simulated worker failure before finalization");
        }).when(worker).execute(queued.id());

        SyncDispatchLoop loop = new SyncDispatchLoop(
                repository, worker, service, Runnable::run, market, reference, CLOCK, 1, false);

        loop.tick();
        verify(repository).finishExecution(
                eq(queued.id()),
                eq(SyncExecutionStatus.FAILED_PERMANENT),
                any(Instant.class),
                eq("SYNC_WORKER_FAILURE"),
                any());
        loop.tick();
        loop.tick();

        verify(repository).interruptRunning(queued.id(), NOW);
        verify(market, times(2)).discardStaging(queued.id());
        verify(repository).completeStagingCleanup(queued.id());
        verify(worker).execute(queued.id());
    }

    @Test
    void retriesStagingCleanupWhenItFailsAfterSuccessfulTerminalization() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncExecutionWorker worker = mock(SyncExecutionWorker.class);
        SyncService service = mock(SyncService.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        Execution successful = execution(
                UUID.randomUUID(), SyncExecutionStatus.SUCCEEDED, "US|Normal|Alliance");
        when(repository.pendingStagingCleanup(100))
                .thenReturn(List.of(successful), List.of(successful), List.of());
        AtomicInteger cleanupAttempts = new AtomicInteger();
        doAnswer(invocation -> {
            if (cleanupAttempts.getAndIncrement() == 0) {
                throw new DataAccessResourceFailureException("temporary cleanup outage");
            }
            return null;
        }).when(market).discardStaging(successful.id());
        SyncDispatchLoop loop = new SyncDispatchLoop(
                repository, worker, service, Runnable::run, market, reference, CLOCK, 1, false);

        loop.tick();
        loop.tick();

        verify(market, times(2)).discardStaging(successful.id());
        verify(repository).completeStagingCleanup(successful.id());
    }

    @Test
    void doesNotInterruptARegisteredWorkerDuringRuntimeReconciliation()
            throws InterruptedException {
        SyncRepository repository = mock(SyncRepository.class);
        SyncExecutionWorker worker = mock(SyncExecutionWorker.class);
        SyncService service = mock(SyncService.class);
        MarketCurrentPublicationPort market = mock(MarketCurrentPublicationPort.class);
        ProfessionReferencePublication reference = mock(ProfessionReferencePublication.class);
        UUID executionId = UUID.randomUUID();
        Execution queued = execution(
                executionId, SyncExecutionStatus.QUEUED, "US|Normal|Alliance");
        Execution running = execution(
                executionId, SyncExecutionStatus.RUNNING, "US|Normal|Alliance");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(repository.queuedExecutions(any(Instant.class), eq(2)))
                .thenReturn(List.of(queued), List.of());
        when(repository.runningExecutions(anyInt())).thenReturn(List.of(), List.of(running));
        doAnswer(invocation -> {
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return null;
        }).when(worker).execute(queued.id());
        ExecutorService workerExecutor = Executors.newSingleThreadExecutor();
        SyncDispatchLoop loop = new SyncDispatchLoop(
                repository, worker, service, workerExecutor, market, reference, CLOCK, 1, false);

        try {
            loop.tick();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            loop.tick();
            verify(repository, never()).interruptRunning(queued.id(), NOW);
        } finally {
            release.countDown();
            workerExecutor.shutdown();
            assertTrue(workerExecutor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static Execution execution(SyncExecutionStatus status, String datasetKey) {
        return execution(UUID.randomUUID(), status, datasetKey);
    }

    private static Execution execution(
            UUID id, SyncExecutionStatus status, String datasetKey) {
        return new Execution(
                id,
                datasetKey.equals("GLOBAL") ? SyncWorkflow.CATALOG : SyncWorkflow.CURRENT_MARKET,
                datasetKey,
                SyncTriggerType.MANUAL,
                "test-provider",
                "correlation-" + id,
                status,
                status == SyncExecutionStatus.RUNNING ? "FETCHING" : "QUEUED",
                null,
                null,
                NOW.minusSeconds(5),
                NOW.plusSeconds(300),
                NOW.plusSeconds(3600),
                status == SyncExecutionStatus.RUNNING ? NOW : null,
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
