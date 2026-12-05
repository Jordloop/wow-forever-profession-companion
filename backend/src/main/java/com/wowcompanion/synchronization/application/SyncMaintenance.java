package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SyncMaintenance {
    private static final Logger LOGGER = LoggerFactory.getLogger(SyncMaintenance.class);
    private final MarketHistoryPublication history;
    private final SyncRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private ScheduledExecutorService scheduler;

    public SyncMaintenance(MarketHistoryPublication history, SyncRepository repository,
                           PlatformTransactionManager transactionManager, Clock clock) {
        this.history = history;
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @jakarta.annotation.PostConstruct
    void start() {
        cleanup();
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "sync-maintenance");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::afterSuccess, 1, 1, TimeUnit.HOURS);
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    public void cleanup() {
        history.cleanupTkHistory();
        transactions.executeWithoutResult(status ->
                repository.deleteExpiredLogs(clock.instant().minus(Duration.ofDays(30))));
    }

    public void afterSuccess() {
        try {
            cleanup();
        } catch (RuntimeException exception) {
            LOGGER.error("Synchronization maintenance failed with {}.", exception.getClass().getSimpleName());
        }
    }
}
