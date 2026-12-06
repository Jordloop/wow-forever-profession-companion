package com.wowcompanion.synchronization.provider.tk;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.persistence.TkMarketPollLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

class TkApiClientTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private final TkMarketPollLimiter limiter = mock(TkMarketPollLimiter.class);
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> requestQuery = new AtomicReference<>();
    private HttpServer server;
    private TkApiClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/api/m/us-2-111", exchange -> {
            requests.incrementAndGet();
            requestQuery.set(exchange.getRequestURI().getRawQuery());
            if (exchange.getRequestURI().getPath().endsWith("/item/11")) {
                exchange.getResponseHeaders().add("Retry-After", "90");
                exchange.sendResponseHeaders(503, -1);
            } else if (exchange.getRequestURI().getPath().contains("/item/")) {
                exchange.getResponseHeaders().add("Retry-After", "90");
                exchange.sendResponseHeaders(429, -1);
            } else {
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(body);
                }
            }
            exchange.close();
        });
        server.start();
        client = new TkApiClient(HttpClient.newHttpClient(), new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC), limiter,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void reservesOverviewBeforeSendingAndPreservesRetrievalTime() {
        assertEquals(NOW, client.overview().retrievedAt());
        assertEquals(1, requests.get());
        verify(limiter).reserve("us-2-111");
    }

    @Test
    void hourlyReservationDenialPreventsAnotherOverviewRequest() {
        doNothing().doThrow(new SyncProviderException(
                FailureClassification.RATE_LIMITED, "TK_MARKET_POLL_LIMIT", NOW.plusSeconds(3600)))
                .when(limiter).reserve("us-2-111");
        client.overview();
        var exception = assertThrows(SyncProviderException.class, client::overview);
        assertEquals("TK_MARKET_POLL_LIMIT", exception.code());
        assertEquals(1, requests.get());
    }

    @Test
    void recordsProviderRetryAfterWithoutRetryingHistory() {
        var exception = assertThrows(SyncProviderException.class, () -> client.history(10));
        assertEquals("TK_RATE_LIMITED", exception.code());
        assertEquals(NOW.plusSeconds(90), exception.retryAfter());
        assertEquals(1, requests.get());
        assertEquals("hours=720", requestQuery.get());
        verify(limiter).deferUntil(NOW.plusSeconds(90));
    }

    @Test
    void respectsRetryAfterOnUnavailableResponseWithoutRetrying() {
        var exception = assertThrows(SyncProviderException.class, () -> client.history(11));
        assertEquals("TK_TEMPORARILY_UNAVAILABLE", exception.code());
        assertEquals(NOW.plusSeconds(90), exception.retryAfter());
        assertEquals(1, requests.get());
        verify(limiter).deferUntil(NOW.plusSeconds(90));
    }
}
