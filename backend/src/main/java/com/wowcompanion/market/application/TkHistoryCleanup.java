package com.wowcompanion.market.application;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.wowcompanion.market.persistence.MarketPublicationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TkHistoryCleanup {
    private static final Logger LOGGER = LoggerFactory.getLogger(TkHistoryCleanup.class);
    private final MarketPublicationRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private ScheduledExecutorService scheduler;

    public TkHistoryCleanup(
            MarketPublicationRepository repository,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @jakarta.annotation.PostConstruct
    void start() {
        cleanup();
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "tk-history-cleanup");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::safeCleanup, 1, 1, TimeUnit.MINUTES);
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    public int cleanup() {
        Integer removed = transactions.execute(status ->
                repository.cleanupTkHistory(clock.instant().minus(Duration.ofDays(7)), 5000));
        if (removed == null) {
            throw new IllegalStateException("TK history cleanup did not complete.");
        }
        return removed;
    }

    private void safeCleanup() {
        try {
            cleanup();
        } catch (RuntimeException exception) {
            LOGGER.error("TK history cleanup failed with {}.", exception.getClass().getSimpleName());
        }
    }
}
