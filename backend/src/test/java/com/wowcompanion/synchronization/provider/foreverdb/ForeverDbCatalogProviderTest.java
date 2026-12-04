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
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.shared.domain.SyncCoverage;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForeverDbCatalogProviderTest {
    private HttpServer server;
    private final AtomicInteger pageRequests = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/api/v1/items", exchange -> {
            int offset = java.util.Arrays.stream(
                            exchange.getRequestURI().getQuery().split("&"))
                    .filter(parameter -> parameter.startsWith("offset="))
                    .map(parameter -> parameter.substring("offset=".length()))
                    .mapToInt(Integer::parseInt)
                    .findFirst()
                    .orElseThrow();
            pageRequests.incrementAndGet();
            String body = offset == 0 ? """
                {"data":[
                  {"id":1001,"name":"Licensed Item","sources":[
                    {"key":"foreverdb","licence":"GPL-3.0","label":"ForeverDB","url":"https://foreverdb.net"}
                  ]},
                  {"id":1002,"name":"Explicit Null","sellPrice":null,"sources":[
                    {"key":"everloot","licence":"MIT","label":"Everloot","url":"https://example.org"}
                  ]}
                ],"meta":{"total":4,"offset":0,"limit":100,"next":2}}
                """ : """
                {"data":[
                  {"id":1003,"name":"Explicit Zero","sellPrice":0,"sources":[
                    {"key":"cmangos","licence":"GPL-3.0","label":"CMaNGOS classic-db","url":"https://example.org"}
                  ]},
                  {"id":1004,"name":"Unresolved","sellPrice":5,"sources":[
                    {"key":"client","licence":"unknown","label":"Client","url":"https://example.org"}
                  ]}
                ],"meta":{"total":4,"offset":2,"limit":100,"next":null}}
                """;
            respond(exchange, body);
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void paginatesAndKeepsAbsentNullZeroAndUnresolvedFieldsDistinct() {
        var provider = provider();
        NormalizedBatch.CatalogBatch batch = (NormalizedBatch.CatalogBatch)
                provider.fetch(
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        (phase, current, total) -> {});

        assertEquals(2, pageRequests.get());
        assertNull(batch.sourceObservedAt());
        assertEquals(3, batch.items().size());
        assertEquals(new SyncCoverage(4, 3, 3, 1, 0), batch.coverage());

        var absent = batch.items().getFirst();
        assertEquals("1001", absent.providerItemId());
        assertFalse(absent.vendorSellPricePresent());
        assertNull(absent.vendorSellCopper());
        assertNull(absent.canonicalId());

        var explicitNull = batch.items().get(1);
        assertTrue(explicitNull.vendorSellPricePresent());
        assertNull(explicitNull.vendorSellCopper());
        var explicitZero = batch.items().get(2);
        assertTrue(explicitZero.vendorSellPricePresent());
        assertEquals(0L, explicitZero.vendorSellCopper());
        assertEquals("GPL-3.0", explicitZero.sources().getFirst().licence());
    }

    private ForeverDbCatalogProvider provider() {
        URI baseUri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
        var properties = new ForeverDbProviderProperties("synthetic-key");
        var client = new ForeverDbApiClient(
                properties, httpClient, new ObjectMapper(), clock, baseUri, Duration.ZERO);
        return new ForeverDbCatalogProvider(
                properties, client, new ForeverDbRightsPolicy(), clock);
    }

    private static void respond(
            com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] content = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, content.length);
        try (var output = exchange.getResponseBody()) {
            output.write(content);
        }
    }
}
