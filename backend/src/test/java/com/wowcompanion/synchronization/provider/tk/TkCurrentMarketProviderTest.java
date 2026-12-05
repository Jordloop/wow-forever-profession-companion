package com.wowcompanion.synchronization.provider.tk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.persistence.TkIdentityDiagnostics;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TkCurrentMarketProviderTest {
    private static final String RESPONSE = """
            {"house":{"key":"us-2-111","region":"us","faction":"alliance",
              "ruleset":2,"grp":2,"house":111,"snapshot":1000,
              "items":1,"units":8,"listings":2},"t":1000,
              "f":["listed","median","ask","listings"],
              "items":[{"id":10,"name":"One","o":[8,30,10,2]}]}
            """;
    private final TkApiClient client = mock(TkApiClient.class);
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final TkIdentityDiagnostics diagnostics = mock(TkIdentityDiagnostics.class);
    private final TkCurrentMarketProvider provider = new TkCurrentMarketProvider(
            true, true, false, client, new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog), false), diagnostics);
    private final UUID executionId = UUID.randomUUID();
    private final SyncRequest request =
            new SyncRequest("US|Normal|Alliance", "US|Normal|Alliance",
                    executionId.toString(), "correlation");

    @Test
    void publishesOnlyWithCompleteConfirmedIdentities() {
        response();
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(
                Map.of("10", new CatalogLookup.Item(1, 101, "One")));
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of());
        List<Long> progress = new ArrayList<>();
        var result = provider.fetch(request, (phase, current, total) -> {
            progress.add(current);
            progress.add(total);
        });
        var batch = assertInstanceOf(NormalizedBatch.CurrentMarketBatch.class, result);
        assertEquals(101, batch.aggregates().getFirst().canonicalItemId());
        assertEquals(List.of(1L, 1L), progress);
        verify(diagnostics).record(eq(executionId), any());
    }

    @Test
    void savesUnresolvedDiagnosticsWhenNothingCanBeMapped() {
        response();
        when(catalog.findByProviderItemIds(eq("TK"), anySet())).thenReturn(Map.of());
        when(catalog.findByProviderItemIds(eq("FOREVERDB"), anySet())).thenReturn(Map.of());
        var exception = assertThrows(SyncProviderException.class,
                () -> provider.fetch(request, (phase, current, total) -> {}));
        assertEquals("TK_IDENTITY_UNRESOLVED", exception.code());
        verify(diagnostics).record(eq(executionId), any());
    }

    @Test
    void rejectsUnsupportedScopeBeforeProviderRequest() {
        var other = new SyncRequest("EU|Normal|Alliance", null, executionId.toString(), "c");
        assertThrows(SyncProviderException.class, () -> provider.fetch(other, (a, b, c) -> {}));
        verify(client, never()).overview();
    }

    @Test
    void singleRequestModeCannotIssueAnotherRequestAfterFailure() {
        when(client.overview()).thenThrow(new SyncProviderException(
                com.wowcompanion.synchronization.domain.FailureClassification.TRANSIENT,
                "TK_TRANSPORT_FAILED", null));
        var single = new TkCurrentMarketProvider(
                true, true, true, client, new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog), false),
                diagnostics);
        assertThrows(SyncProviderException.class, () -> single.fetch(request, (a, b, c) -> {}));
        var spent = assertThrows(SyncProviderException.class, () -> single.fetch(request, (a, b, c) -> {}));
        assertEquals("TK_REQUEST_AUTHORIZATION_SPENT", spent.code());
        assertEquals(com.wowcompanion.synchronization.domain.ProviderAvailability.UNAVAILABLE,
                single.availability());
        verify(client).overview();
    }

    @Test
    void currentMarketCanBeDisabledWhileTkHistoryRemainsEnabled() {
        var disabled = new TkCurrentMarketProvider(
                true, false, false, client,
                new TkCurrentMarketNormalizer(new TkIdentityResolver(catalog), false), diagnostics);
        assertEquals(com.wowcompanion.synchronization.domain.ProviderAvailability.UNAVAILABLE,
                disabled.availability());
        var failure = assertThrows(SyncProviderException.class,
                () -> disabled.fetch(request, (a, b, c) -> {}));
        assertEquals("TK_CURRENT_DISABLED", failure.code());
        verify(client, never()).overview();
    }

    private void response() {
        when(client.overview()).thenReturn(new TkApiClient.Response(
                new ObjectMapper().readTree(RESPONSE), Instant.ofEpochMilli(2000)));
    }
}
