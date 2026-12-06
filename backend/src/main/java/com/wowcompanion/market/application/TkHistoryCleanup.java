package com.wowcompanion.market.application;

import java.time.Clock;
import java.time.Duration;
import com.wowcompanion.market.persistence.MarketPublicationRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TkHistoryCleanup {
    private final MarketPublicationRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public TkHistoryCleanup(
            MarketPublicationRepository repository,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public int cleanup() {
        Integer removed = transactions.execute(status -> {
            int total = 0;
            int batch;
            do {
                batch = repository.cleanupTkHistory(clock.instant().minus(Duration.ofDays(30)), 5000);
                total += batch;
            } while (batch != 0);
            repository.enforceTkHistoryBudget();
            return total;
        });
        if (removed == null) {
            throw new IllegalStateException("TK history cleanup did not complete.");
        }
        return removed;
    }
}
