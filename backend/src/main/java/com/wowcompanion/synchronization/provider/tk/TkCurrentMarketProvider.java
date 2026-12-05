package com.wowcompanion.synchronization.provider.tk;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.TkIdentityDiagnostics;
import com.wowcompanion.synchronization.provider.SyncProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class TkCurrentMarketProvider implements SyncProvider {
    private final boolean enabled;
    private final boolean currentEnabled;
    private final boolean singleRequest;
    private final AtomicBoolean requestAttempted = new AtomicBoolean();
    private final TkApiClient client;
    private final TkCurrentMarketNormalizer normalizer;
    private final TkIdentityDiagnostics diagnostics;

    public TkCurrentMarketProvider(
            @Value("${app.providers.tk.enabled:false}") boolean enabled,
            @Value("${app.providers.tk.current-enabled:true}") boolean currentEnabled,
            @Value("${app.providers.tk.single-request:false}") boolean singleRequest,
            TkApiClient client,
            TkCurrentMarketNormalizer normalizer,
            TkIdentityDiagnostics diagnostics) {
        this.enabled = enabled;
        this.currentEnabled = currentEnabled;
        this.singleRequest = singleRequest;
        this.client = client;
        this.normalizer = normalizer;
        this.diagnostics = diagnostics;
    }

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
        if (!enabled) {
            return ProviderAvailability.NOT_CONFIGURED;
        }
        return currentEnabled && (!singleRequest || !requestAttempted.get())
                ? ProviderAvailability.READY : ProviderAvailability.UNAVAILABLE;
    }

    @Override
    public NormalizedBatch fetch(SyncRequest request, SyncProgress progress) {
        if (!enabled) {
            throw failure("TK_NOT_CONFIGURED", FailureClassification.UNAVAILABLE);
        }
        if (!currentEnabled) {
            throw failure("TK_CURRENT_DISABLED", FailureClassification.UNAVAILABLE);
        }
        if (!"US|Normal|Alliance".equals(request.datasetKey())) {
            throw failure("TK_MARKET_SCOPE_UNSUPPORTED", FailureClassification.INVALID_DATA);
        }
        if (singleRequest && !requestAttempted.compareAndSet(false, true)) {
            throw failure("TK_REQUEST_AUTHORIZATION_SPENT", FailureClassification.UNAVAILABLE);
        }
        TkApiClient.Response response = client.overview();
        TkCurrentMarketNormalizer.Result result =
                normalizer.normalize(response.value(), response.retrievedAt());
        diagnostics.record(UUID.fromString(request.executionId()), result.identities());
        long resolved = result.identities().entries().stream()
                .filter(TkIdentityResolver.Entry::resolved).count();
        progress.report("NORMALIZING", resolved, (long) result.identities().entries().size());
        if (!result.identities().entries().isEmpty() && resolved == 0) {
            throw failure("TK_IDENTITY_UNRESOLVED", FailureClassification.INVALID_DATA);
        }
        return result.batch();
    }

    private static SyncProviderException failure(String code, FailureClassification classification) {
        return new SyncProviderException(classification, code, null);
    }
}
