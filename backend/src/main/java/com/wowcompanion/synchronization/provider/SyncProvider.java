package com.wowcompanion.synchronization.provider;

import java.time.Instant;

import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;

public interface SyncProvider {
    String providerId();

    SyncWorkflow workflow();

    ProviderAvailability availability();

    default int maximumHistoricalRetentionDays() {
        return 7;
    }

    NormalizedBatch fetch(SyncRequest request, SyncProgress progress)
            throws SyncProviderException;

    record SyncRequest(
            String datasetKey,
            String marketKey,
            String executionId,
            String correlationId) {}

    @FunctionalInterface
    interface SyncProgress {
        void report(String phase, Long current, Long total);
    }

    @FunctionalInterface
    interface RetryClock {
        Instant now();
    }
}
