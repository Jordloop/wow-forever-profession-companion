package com.wowcompanion.synchronization;

import java.util.function.Supplier;

import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider;

public final class DeterministicSyncProvider implements SyncProvider {
    private final SyncWorkflow workflow;
    private final Supplier<NormalizedBatch> response;

    public DeterministicSyncProvider(SyncWorkflow workflow, Supplier<NormalizedBatch> response) {
        this.workflow = workflow;
        this.response = response;
    }

    @Override
    public String providerId() {
        return "deterministic-test-provider";
    }

    @Override
    public SyncWorkflow workflow() {
        return workflow;
    }

    @Override
    public ProviderAvailability availability() {
        return ProviderAvailability.READY;
    }

    @Override
    public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
        return response.get();
    }
}
