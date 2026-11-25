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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
        Execution interrupted = execution(SyncExecutionStatus.RUNNING, "US|Normal|Alliance");
        Execution queued = execution(SyncExecutionStatus.QUEUED, "GLOBAL");
        when(repository.interruptRunning(NOW)).thenReturn(List.of(interrupted));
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
        } finally {
            loop.stop();
            workerExecutor.shutdownNow();
        }
    }

    private static Execution execution(SyncExecutionStatus status, String datasetKey) {
        UUID id = UUID.randomUUID();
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
