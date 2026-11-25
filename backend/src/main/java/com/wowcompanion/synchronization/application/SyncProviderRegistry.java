package com.wowcompanion.synchronization.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider;
import org.springframework.stereotype.Component;

@Component
public class SyncProviderRegistry {
    private final Map<SyncWorkflow, SyncProvider> providers = new EnumMap<>(SyncWorkflow.class);

    public SyncProviderRegistry(List<SyncProvider> providers) {
        for (SyncProvider provider : providers) {
            if (this.providers.putIfAbsent(provider.workflow(), provider) != null) {
                throw new IllegalStateException(
                        "Only one production synchronization provider may own each workflow.");
            }
        }
    }

    public Optional<SyncProvider> provider(SyncWorkflow workflow) {
        return Optional.ofNullable(providers.get(workflow));
    }

    public List<SyncProvider> providers() {
        return List.copyOf(providers.values());
    }
}
