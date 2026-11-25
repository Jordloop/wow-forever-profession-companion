package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SyncDispatchLoop {
    private static final Logger LOGGER = LoggerFactory.getLogger(SyncDispatchLoop.class);

    private final SyncRepository repository;
    private final SyncExecutionWorker worker;
    private final SyncService service;
    private final Executor executor;
    private final MarketCurrentPublicationPort currentMarket;
    private final ProfessionReferencePublication referencePublication;
    private final Clock clock;
    private final int maximumConcurrency;
    private final boolean schedulingEnabled;
    // Register before executor submission; workers persist RUNNING only after this reservation.
    private final Set<UUID> dispatched = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService scheduler;

    public SyncDispatchLoop(
            SyncRepository repository,
            SyncExecutionWorker worker,
            SyncService service,
            @Qualifier("syncWorkerExecutor") Executor executor,
            MarketCurrentPublicationPort currentMarket,
            ProfessionReferencePublication referencePublication,
            Clock clock,
            @Value("${app.synchronization.worker-count:3}") int maximumConcurrency,
            @Value("${app.synchronization.scheduling.enabled:false}") boolean schedulingEnabled) {
        this.repository = repository;
        this.worker = worker;
        this.service = service;
        this.executor = executor;
        this.currentMarket = currentMarket;
        this.referencePublication = referencePublication;
        this.clock = clock;
        this.maximumConcurrency = maximumConcurrency;
        this.schedulingEnabled = schedulingEnabled;
        if (maximumConcurrency < 1) {
            throw new IllegalArgumentException("Synchronization worker count must be positive.");
        }
    }

    @jakarta.annotation.PostConstruct
    void start() {
        for (Execution execution : repository.interruptRunning(clock.instant())) {
            LOGGER.info("Recovered interrupted synchronization execution {}.", execution.id());
        }
        ThreadFactory factory = task -> {
            Thread thread = new Thread(task, "sync-dispatcher");
            thread.setDaemon(true);
            return thread;
        };
        scheduler = Executors.newSingleThreadScheduledExecutor(factory);
        scheduler.scheduleWithFixedDelay(this::safeTick, 0, 1, TimeUnit.SECONDS);
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void safeTick() {
        try {
            tick();
        } catch (RuntimeException exception) {
            LOGGER.error(
                    "Synchronization dispatch scan failed with {}.",
                    exception.getClass().getSimpleName());
        }
    }

    void tick() {
        reconcileAbandonedExecutions();
        processPendingStagingCleanup();
        repository.expireQueued(clock.instant());
        repository.expireRetryWaits(clock.instant());
        if (schedulingEnabled) {
            scheduleDueWorkflows();
        }
        if (dispatched.size() >= maximumConcurrency) {
            return;
        }
        int scanLimit = Math.min(maximumConcurrency * 2, 100);
        for (Execution execution : repository.queuedExecutions(clock.instant(), scanLimit)) {
            if (dispatched.size() >= maximumConcurrency) {
                return;
            }
            if (!dispatched.add(execution.id())) {
                continue;
            }
            try {
                executor.execute(() -> run(execution));
            } catch (RejectedExecutionException exception) {
                dispatched.remove(execution.id());
                repository.recordDispatchRejected(execution.id());
                LOGGER.warn(
                        "Synchronization execution {} remains queued after executor capacity rejection.",
                        execution.id());
            }
        }
    }

    private void run(Execution execution) {
        try {
            worker.execute(execution.id());
        } catch (RuntimeException exception) {
            LOGGER.error(
                    "Synchronization dispatch for execution {} failed with {}.",
                    execution.id(),
                    exception.getClass().getSimpleName());
            try {
                repository.execution(execution.id()).ifPresent(current -> {
                    if (!current.status().isTerminal()) {
                        repository.finishExecution(
                                execution.id(),
                                SyncExecutionStatus.FAILED_PERMANENT,
                                clock.instant(),
                                "SYNC_WORKER_FAILURE",
                                "Synchronization worker failed unexpectedly; inspect server diagnostics.");
                    }
                });
            } catch (RuntimeException persistenceException) {
                LOGGER.error(
                        "Could not finalize failed synchronization execution {} ({}).",
                        execution.id(),
                        persistenceException.getClass().getSimpleName());
            }
        } finally {
            dispatched.remove(execution.id());
            try {
                processPendingStagingCleanup();
            } catch (RuntimeException exception) {
                LOGGER.error(
                        "Could not scan pending staging cleanup after execution {} ({}).",
                        execution.id(),
                        exception.getClass().getSimpleName());
            }
        }
    }

    private void reconcileAbandonedExecutions() {
        for (Execution execution : repository.runningExecutions(Math.min(maximumConcurrency * 2, 100))) {
            if (dispatched.contains(execution.id())) {
                continue;
            }
            if (repository.interruptRunning(execution.id(), clock.instant())) {
                LOGGER.warn(
                        "Recovered abandoned synchronization execution {}.",
                        execution.id());
            }
        }
    }

    private void processPendingStagingCleanup() {
        for (Execution execution : repository.pendingStagingCleanup(100)) {
            try {
                discardStaging(execution);
                repository.completeStagingCleanup(execution.id());
            } catch (RuntimeException exception) {
                LOGGER.error(
                        "Staging cleanup remains pending for synchronization {} ({}).",
                        execution.id(),
                        exception.getClass().getSimpleName());
            }
        }
    }

    private void scheduleDueWorkflows() {
        for (SyncWorkflow workflow : SyncWorkflow.values()) {
            if (workflow.marketScoped()) {
                service.defaultMarket().ifPresent(market -> service.schedule(workflow, market));
            } else {
                service.schedule(workflow, null);
            }
        }
    }

    private void discardStaging(Execution execution) {
        if (execution.workflow() == SyncWorkflow.CURRENT_MARKET) {
            currentMarket.discardStaging(execution.id());
        } else if (execution.workflow() == SyncWorkflow.PROFESSION_REFERENCE) {
            referencePublication.discardStaging(execution.id());
        }
    }
}
