package com.wowcompanion.synchronization.provider.foreverdb;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForeverDbApiClientTest {
    private HttpServer server;
    private ExecutorService serverExecutor;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicInteger activeSerialRequests = new AtomicInteger();
    private final AtomicInteger maximumActiveSerialRequests = new AtomicInteger();
    private final CountDownLatch firstResponseStarted = new CountDownLatch(1);
    private final CountDownLatch releaseFirstResponse = new CountDownLatch(1);
    private final CountDownLatch secondRequestStarted = new CountDownLatch(1);
    private String lastApiKey;
    private String lastUserAgent;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverExecutor = Executors.newCachedThreadPool();
        server.setExecutor(serverExecutor);
        server.createContext("/api/v1/meta", exchange -> {
            hits.incrementAndGet();
            lastApiKey = exchange.getRequestHeaders().getFirst("X-API-Key");
            lastUserAgent = exchange.getRequestHeaders().getFirst("User-Agent");
            respond(exchange, 200, "{\"data\":{\"build\":\"test\"},\"meta\":{}}");
        });
        server.createContext("/api/v1/unauthorized", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 403, "synthetic-secret-error-body");
        });
        server.createContext("/api/v1/subscription", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 402, "synthetic-subscription-body");
        });
        server.createContext("/api/v1/limited", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "15");
            respond(exchange, 429, "synthetic-rate-limit-body");
        });
        server.createContext("/api/v1/redirect", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "/api/v1/meta");
            respond(exchange, 302, "synthetic-redirect-body");
        });
        server.createContext("/api/v1/items", exchange ->
                respond(exchange, 503, "synthetic-secret-error-body"));
        server.createContext("/api/v1/serial", exchange -> {
            int active = activeSerialRequests.incrementAndGet();
            maximumActiveSerialRequests.accumulateAndGet(active, Math::max);
            try {
                exchange.sendResponseHeaders(200, 0);
                try (var body = exchange.getResponseBody()) {
                    if ("order=first".equals(exchange.getRequestURI().getQuery())) {
                        body.write("{\"data\":".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        body.flush();
                        firstResponseStarted.countDown();
                        if (!releaseFirstResponse.await(5, TimeUnit.SECONDS)) {
                            throw new IOException("Timed out waiting to release the first response.");
                        }
                        body.write("{\"build\":\"first\"},\"meta\":{}}"
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    } else {
                        secondRequestStarted.countDown();
                        body.write("{\"data\":{\"build\":\"second\"},\"meta\":{}}"
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("The synthetic response was interrupted.", exception);
            } finally {
                activeSerialRequests.decrementAndGet();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        releaseFirstResponse.countDown();
        server.stop(0);
        serverExecutor.shutdownNow();
    }

    @Test
    void sendsOnlyTheConfiguredCredentialAndIdentifyingUserAgentToTheDocumentedOrigin() {
        assertEquals(URI.create("https://api.foreverdb.net/api/v1"),
                ForeverDbApiClient.API_BASE_URI);
        ForeverDbApiClient client = client("synthetic-key");

        var response = client.get("/meta", Map.of());

        assertEquals("synthetic-key", lastApiKey);
        assertEquals("WoW Forever Profession Companion/1.0", lastUserAgent);
        assertEquals("test", response.data().get("build").stringValue());
        assertEquals(1, hits.get());
    }

    @Test
    void refusesRequestsWithoutConfigurationAndSanitizesAuthorizationFailures() {
        ForeverDbApiClient unconfigured = client("");
        SyncProviderException missing = assertThrows(
                SyncProviderException.class, () -> unconfigured.get("/meta", Map.of()));
        assertEquals("FOREVERDB_NOT_CONFIGURED", missing.code());
        assertEquals(0, hits.get());

        SyncProviderException unauthorized = assertThrows(
                SyncProviderException.class,
                () -> client("synthetic-key").get("/unauthorized", Map.of()));
        assertEquals(FailureClassification.UNAUTHORIZED, unauthorized.classification());
        assertEquals("FOREVERDB_AUTHORIZATION_FAILED", unauthorized.code());
        assertTrue(!unauthorized.getMessage().contains("synthetic"));
    }

    @Test
    void blocksPaidUsageAndRedirectsAndHonorsRateLimitMetadataWithoutExposingBodies() {
        SyncProviderException subscription = assertThrows(
                SyncProviderException.class,
                () -> client("synthetic-key").get("/subscription", Map.of()));
        assertEquals(FailureClassification.UNAVAILABLE, subscription.classification());
        assertEquals("FOREVERDB_SUBSCRIPTION_REQUIRED", subscription.code());
        assertTrue(!subscription.getMessage().contains("synthetic-subscription-body"));

        SyncProviderException rateLimited = assertThrows(
                SyncProviderException.class,
                () -> client("synthetic-key").get("/limited", Map.of()));
        assertEquals(FailureClassification.RATE_LIMITED, rateLimited.classification());
        assertEquals(Instant.parse("2026-01-01T12:00:15Z"), rateLimited.retryAfter());

        SyncProviderException redirect = assertThrows(
                SyncProviderException.class,
                () -> client("synthetic-key").get("/redirect", Map.of()));
        assertEquals("FOREVERDB_REQUEST_REJECTED", redirect.code());
        assertEquals(3, hits.get());
    }

    @Test
    void serializesConcurrentRequestsUntilEachResponseBodyIsConsumed() throws Exception {
        ForeverDbApiClient client = client("synthetic-key");
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Future<ForeverDbApiClient.ApiResponse> first =
                    callers.submit(() -> client.get("/serial", Map.of("order", "first")));
            assertTrue(firstResponseStarted.await(2, TimeUnit.SECONDS));

            Future<ForeverDbApiClient.ApiResponse> second =
                    callers.submit(() -> client.get("/serial", Map.of("order", "second")));
            assertFalse(secondRequestStarted.await(150, TimeUnit.MILLISECONDS));

            releaseFirstResponse.countDown();
            assertEquals("first", first.get(2, TimeUnit.SECONDS).data().get("build").stringValue());
            assertEquals("second", second.get(2, TimeUnit.SECONDS).data().get("build").stringValue());
            assertTrue(secondRequestStarted.await(2, TimeUnit.SECONDS));
            assertEquals(1, maximumActiveSerialRequests.get());
        } finally {
            releaseFirstResponse.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void logsOnlySafeCatalogFailureDetails() {
        Logger logger = (Logger) LoggerFactory.getLogger(ForeverDbApiClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SyncProviderException failure = assertThrows(SyncProviderException.class,
                    () -> client("synthetic-key").get("/items",
                            Map.of("offset", "700", "q", "private-query")));
            assertEquals("FOREVERDB_TEMPORARILY_UNAVAILABLE", failure.code());
            String message = appender.list.getFirst().getFormattedMessage();
            assertTrue(message.contains("endpoint=/api/v1/items offset=700 status=503"));
            assertFalse(message.contains("synthetic"));
            assertFalse(message.contains("private-query"));
            assertThrows(SyncProviderException.class,
                    () -> client("synthetic-key").get("/items",
                            Map.of("offset", "private-offset")));
            String invalidOffsetMessage = appender.list.getLast().getFormattedMessage();
            assertTrue(invalidOffsetMessage.contains("offset=unknown status=503"));
            assertFalse(invalidOffsetMessage.contains("private-offset"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private ForeverDbApiClient client(String apiKey) {
        URI baseUri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return new ForeverDbApiClient(
                new ForeverDbProviderProperties(apiKey),
                httpClient,
                new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC),
                baseUri,
                Duration.ZERO);
    }

    private static void respond(
            com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] content = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, content.length);
        try (var output = exchange.getResponseBody()) {
            output.write(content);
        }
    }
}
