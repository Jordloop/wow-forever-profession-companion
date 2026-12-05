package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.application.MarketHistoryLoader;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ExternalServiceException;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.persistence.TkHistoryCache;
import com.wowcompanion.synchronization.provider.tk.TkApiClient;
import com.wowcompanion.synchronization.provider.tk.TkHistoryNormalizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TkHistoryLoader implements MarketHistoryLoader {
    private final boolean enabled;
    private final CatalogLookup catalog;
    private final MarketCurrentPublicationPort currentMarket;
    private final TkApiClient client;
    private final TkHistoryNormalizer normalizer;
    private final TkHistoryCache cache;
    private final TkHistoryPublisher publisher;
    private final Clock clock;
    private final ConcurrentHashMap<String, CompletableFuture<Void>> inFlight =
            new ConcurrentHashMap<>();

    public TkHistoryLoader(
            @Value("${app.providers.tk.enabled:false}") boolean enabled,
            @Value("${app.providers.tk.history-enabled:false}") boolean historyEnabled,
            CatalogLookup catalog, MarketCurrentPublicationPort currentMarket,
            TkApiClient client, TkHistoryNormalizer normalizer,
            TkHistoryCache cache, TkHistoryPublisher publisher, Clock clock) {
        this.enabled = enabled && historyEnabled;
        this.catalog = catalog;
        this.currentMarket = currentMarket;
        this.client = client;
        this.normalizer = normalizer;
        this.cache = cache;
        this.publisher = publisher;
        this.clock = clock;
    }

    @Override
    public void ensureHistory(long canonicalItemId, MarketScope market) {
        cache.recordAccess(market.key(), canonicalItemId, clock.instant());
        if (!enabled) {
            return;
        }
        if (!"US|Normal|Alliance".equals(market.key())) {
            throw new InvalidRequestException("TK_MARKET_SCOPE_UNSUPPORTED",
                    "TK history is unavailable for this market.");
        }
        if (!currentMarket.currentTkIdentityAvailable(canonicalItemId, market)) {
            throw new InvalidRequestException("TK_IDENTITY_UNRESOLVED",
                    "This item is not mapped in the current TK market publication.");
        }
        String identity = catalog.findProviderItemId("TK", canonicalItemId)
                .orElseThrow(() -> new InvalidRequestException("TK_IDENTITY_UNRESOLVED",
                        "This item has no confirmed TK identity."));
        long providerItemId;
        try {
            providerItemId = Long.parseLong(identity);
        } catch (NumberFormatException exception) {
            throw new InvalidRequestException("TK_IDENTITY_INVALID",
                    "The confirmed TK identity is invalid.");
        }
        if (providerItemId <= 0) {
            throw new InvalidRequestException("TK_IDENTITY_INVALID",
                    "The confirmed TK identity is invalid.");
        }
        Instant now = clock.instant();
        if (cache.fresh(market.key(), canonicalItemId, providerItemId,
                now.minus(Duration.ofHours(1)), now)) {
            return;
        }
        String key = market.key() + "|" + canonicalItemId;
        CompletableFuture<Void> pending = new CompletableFuture<>();
        CompletableFuture<Void> existing = inFlight.putIfAbsent(key, pending);
        if (existing != null) {
            try {
                existing.join();
                return;
            } catch (CompletionException exception) {
                if (exception.getCause() instanceof RuntimeException cause) {
                    throw cause;
                }
                throw exception;
            }
        }
        try {
            now = clock.instant();
            if (!cache.fresh(market.key(), canonicalItemId, providerItemId,
                    now.minus(Duration.ofHours(1)), now)) {
                try {
                    TkApiClient.Response response = client.history(providerItemId);
                    publisher.publish(market, canonicalItemId, providerItemId, response.retrievedAt(),
                            normalizer.normalize(response.value(), providerItemId,
                                    canonicalItemId, response.retrievedAt()));
                } catch (SyncProviderException exception) {
                    throw new ExternalServiceException(exception.code(),
                            exception.classification() == FailureClassification.RATE_LIMITED,
                            exception.retryAfter());
                }
            }
            pending.complete(null);
        } catch (RuntimeException exception) {
            pending.completeExceptionally(exception);
            throw exception;
        } finally {
            inFlight.remove(key, pending);
        }
    }
}
