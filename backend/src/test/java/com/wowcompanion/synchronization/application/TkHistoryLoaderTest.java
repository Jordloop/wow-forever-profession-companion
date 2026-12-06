package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ExternalServiceException;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.persistence.TkHistoryCache;
import com.wowcompanion.synchronization.provider.tk.TkApiClient;
import com.wowcompanion.synchronization.provider.tk.TkHistoryNormalizer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TkHistoryLoaderTest {
    private static final Instant NOW = Instant.parse("2026-01-08T00:00:00Z");
    private static final MarketScope MARKET = new MarketScope("US", "Normal", "Alliance");
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final MarketCurrentPublicationPort currentMarket = mock(MarketCurrentPublicationPort.class);
    private final TkApiClient client = mock(TkApiClient.class);
    private final TkHistoryNormalizer normalizer = mock(TkHistoryNormalizer.class);
    private final TkHistoryCache cache = mock(TkHistoryCache.class);
    private final TkHistoryPublisher publisher = mock(TkHistoryPublisher.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void disabledProviderDoesNotAccessCacheOrNetwork() {
        loader(false).ensureHistory(101, MARKET);
        verify(cache).recordAccess(MARKET.key(), 101, NOW);
        verifyNoInteractions(catalog, currentMarket, client, normalizer, publisher);
    }

    @Test
    void currentMarketEnablementDoesNotEnableHistoryRequests() {
        new TkHistoryLoader(true, false, false, 0, "", catalog, currentMarket, client, normalizer,
                cache, publisher, clock).ensureHistory(101, MARKET);
        verify(cache).recordAccess(MARKET.key(), 101, NOW);
        verifyNoInteractions(catalog, currentMarket, client, normalizer, publisher);
    }

    @Test
    void unresolvedCurrentIdentityCannotLoadHistoryEvenWhenPreviouslyMapped() {
        TkHistoryLoader loader = loader(true);
        when(currentMarket.currentTkIdentityAvailable(101, MARKET)).thenReturn(false);
        loader.ensureHistory(101, MARKET);
        verify(cache).recordAccess(MARKET.key(), 101, NOW);
        verifyNoInteractions(catalog, client);
    }

    @Test
    void freshCacheAvoidsNetworkAndUnmappedIdentityFails() {
        TkHistoryLoader loader = loader(true);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        when(cache.fresh(eq(MARKET.key()), eq(101L), eq(10L), any(), any())).thenReturn(true);
        loader.ensureHistory(101, MARKET);
        verify(client, never()).history(anyLong());
        when(catalog.findProviderItemId("TK", 102)).thenReturn(Optional.empty());
        assertThrows(InvalidRequestException.class, () -> loader.ensureHistory(102, MARKET));
    }

    @Test
    void reportsProviderCooldownWithoutCachingFailure() {
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        when(client.history(10)).thenThrow(new SyncProviderException(
                FailureClassification.RATE_LIMITED, "TK_RATE_LIMITED", NOW.plusSeconds(60)));
        var exception = assertThrows(ExternalServiceException.class,
                () -> loader(true).ensureHistory(101, MARKET));
        assertEquals("TK_RATE_LIMITED", exception.code());
        assertEquals(NOW.plusSeconds(60), exception.retryAfter());
        verifyNoInteractions(publisher);
    }

    @Test
    void oneItemOneAttemptGateRemainsSpentAfterFailure() {
        when(currentMarket.currentTkIdentityAvailable(101, MARKET)).thenReturn(true);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        when(client.history(10)).thenThrow(new SyncProviderException(
                FailureClassification.TRANSIENT, "TK_TRANSPORT_FAILED", null));
        TkHistoryLoader loader = new TkHistoryLoader(true, true, true, 101, "", catalog,
                currentMarket, client, normalizer, cache, publisher, clock);
        var unauthorized = assertThrows(
                InvalidRequestException.class, () -> loader.ensureHistory(102, MARKET));
        assertEquals("TK_HISTORY_ITEM_NOT_AUTHORIZED", unauthorized.code());
        assertThrows(ExternalServiceException.class, () -> loader.ensureHistory(101, MARKET));
        var spent = assertThrows(InvalidRequestException.class, () -> loader.ensureHistory(101, MARKET));
        assertEquals("TK_HISTORY_AUTHORIZATION_SPENT", spent.code());
        verify(client).history(10);
        verify(client, never()).history(102);
        verifyNoInteractions(publisher);
    }

    @Test
    void singleRequestModeKeepsPublishedHistoryReadableWithoutAnotherFetch() {
        when(currentMarket.currentTkIdentityAvailable(101, MARKET)).thenReturn(true);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        var response = new TkApiClient.Response(new ObjectMapper().readTree("{}"), NOW);
        when(client.history(10)).thenReturn(response);
        when(normalizer.normalize(any(), eq(10L), eq(101L), eq(NOW))).thenReturn(List.of());
        TkHistoryLoader loader = new TkHistoryLoader(true, true, true, 101, "", catalog,
                currentMarket, client, normalizer, cache, publisher, clock);
        loader.ensureHistory(101, MARKET);
        loader.ensureHistory(101, MARKET);
        verify(client).history(10);
        verify(publisher).publish(MARKET, 101, 10, NOW, List.of());
    }

    @Test
    void concurrentRequestsForOneItemShareOneFetchIncludingEmptyResults() throws Exception {
        when(currentMarket.currentTkIdentityAvailable(101, MARKET)).thenReturn(true);
        TkHistoryLoader loader = new TkHistoryLoader(true, true, true, 101, "", catalog,
                currentMarket, client, normalizer, cache, publisher, clock);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var fetched = new AtomicBoolean();
        var response = new TkApiClient.Response(new ObjectMapper().readTree("{}"), NOW);
        when(cache.fresh(eq(MARKET.key()), eq(101L), eq(10L), any(), any()))
                .thenAnswer(invocation -> fetched.get());
        doAnswer(invocation -> {
            fetched.set(true);
            return null;
        }).when(publisher).publish(eq(MARKET), eq(101L), eq(10L), eq(NOW), eq(List.of()));
        when(client.history(10)).thenAnswer(invocation -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test did not release request.");
            }
            return response;
        });
        when(normalizer.normalize(any(), eq(10L), eq(101L), eq(NOW))).thenReturn(List.of());
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> loader.ensureHistory(101, MARKET));
            if (!entered.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test request did not start.");
            }
            var second = executor.submit(() -> loader.ensureHistory(101, MARKET));
            verify(catalog, timeout(5000).times(2)).findProviderItemId("TK", 101);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
            verify(client).history(10);
            verify(publisher).publish(MARKET, 101, 10, NOW, List.of());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void pilotAllowlistPermitsOneAttemptPerItemAndRejectsOtherItems() throws Exception {
        when(currentMarket.currentTkIdentityAvailable(anyLong(), eq(MARKET))).thenReturn(true);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        when(catalog.findProviderItemId("TK", 102)).thenReturn(Optional.of("20"));
        var response = new TkApiClient.Response(new ObjectMapper().readTree("{}"), NOW);
        when(client.history(10)).thenReturn(response);
        when(client.history(20)).thenReturn(response);
        when(normalizer.normalize(any(), anyLong(), anyLong(), eq(NOW))).thenReturn(List.of());
        TkHistoryLoader loader = new TkHistoryLoader(true, true, true, 0, "101,102",
                catalog, currentMarket, client, normalizer, cache, publisher, clock);

        loader.ensureHistory(101, MARKET);
        loader.ensureHistory(102, MARKET);
        assertEquals("TK_HISTORY_AUTHORIZATION_SPENT",
                assertThrows(InvalidRequestException.class, () -> loader.ensureHistory(101, MARKET))
                        .code());
        assertEquals("TK_HISTORY_ITEM_NOT_AUTHORIZED",
                assertThrows(InvalidRequestException.class, () -> loader.ensureHistory(103, MARKET))
                        .code());
        verify(client).history(10);
        verify(client).history(20);
    }

    @Test
    void authorizedAllowlistAccepts63ItemsAndRejectsLargerBatches() {
        String allowedItemIds = java.util.stream.LongStream.rangeClosed(1000, 1062)
                .mapToObj(Long::toString)
                .collect(java.util.stream.Collectors.joining(","));
        assertDoesNotThrow(() -> new TkHistoryLoader(true, true, true, 0, allowedItemIds,
                catalog, currentMarket, client, normalizer, cache, publisher, clock));

        String oversizedItemIds = allowedItemIds + ",1063";
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> new TkHistoryLoader(true, true, true, 0, oversizedItemIds,
                        catalog, currentMarket, client, normalizer, cache, publisher, clock));
        assertEquals("The TK history item allowlist exceeds the authorized limit.",
                exception.getMessage());
    }

    @Test
    void pilotHistoryRequestsForDifferentItemsAreSerialized() throws Exception {
        when(currentMarket.currentTkIdentityAvailable(anyLong(), eq(MARKET))).thenReturn(true);
        when(catalog.findProviderItemId("TK", 101)).thenReturn(Optional.of("10"));
        when(catalog.findProviderItemId("TK", 102)).thenReturn(Optional.of("20"));
        var response = new TkApiClient.Response(new ObjectMapper().readTree("{}"), NOW);
        var firstEntered = new CountDownLatch(1);
        var secondEntered = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var active = new java.util.concurrent.atomic.AtomicInteger();
        var maximumActive = new java.util.concurrent.atomic.AtomicInteger();
        when(client.history(anyLong())).thenAnswer(invocation -> {
            int current = active.incrementAndGet();
            maximumActive.accumulateAndGet(current, Math::max);
            try {
                if (invocation.<Long>getArgument(0) == 10L) {
                    firstEntered.countDown();
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test did not release first history request.");
                    }
                } else {
                    secondEntered.countDown();
                }
                return response;
            } finally {
                active.decrementAndGet();
            }
        });
        when(normalizer.normalize(any(), anyLong(), anyLong(), eq(NOW))).thenReturn(List.of());
        TkHistoryLoader loader = new TkHistoryLoader(true, true, true, 0, "101,102",
                catalog, currentMarket, client, normalizer, cache, publisher, clock);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> loader.ensureHistory(101, MARKET));
            if (!firstEntered.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("First history request did not start.");
            }
            var second = executor.submit(() -> loader.ensureHistory(102, MARKET));
            assertFalse(secondEntered.await(100, TimeUnit.MILLISECONDS));
            releaseFirst.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
            assertEquals(1, maximumActive.get());
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    private TkHistoryLoader loader(boolean enabled) {
        when(currentMarket.currentTkIdentityAvailable(anyLong(), eq(MARKET))).thenReturn(true);
        return new TkHistoryLoader(enabled, enabled, false, 0, "", catalog, currentMarket,
                client, normalizer, cache, publisher, clock);
    }
}
