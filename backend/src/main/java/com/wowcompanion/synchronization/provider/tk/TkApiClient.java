package com.wowcompanion.synchronization.provider.tk;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.persistence.TkMarketPollLimiter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class TkApiClient {
    private static final URI DEFAULT_BASE_URI = URI.create("https://auctionhouse.tk.gg");
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private final HttpClient http;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TkMarketPollLimiter limiter;
    private final URI baseUri;

    public TkApiClient(HttpClient http, ObjectMapper mapper, Clock clock,
                       TkMarketPollLimiter limiter) {
        this(http, mapper, clock, limiter, DEFAULT_BASE_URI);
    }

    TkApiClient(HttpClient http, ObjectMapper mapper, Clock clock,
                TkMarketPollLimiter limiter, URI baseUri) {
        this.http = http;
        this.mapper = mapper;
        this.clock = clock;
        this.limiter = limiter;
        this.baseUri = baseUri;
    }

    public Response overview() {
        limiter.checkCooldown();
        limiter.reserve("us-2-111");
        return get("/api/m/us-2-111");
    }

    public synchronized Response history(long providerItemId) {
        if (providerItemId <= 0) {
            throw new IllegalArgumentException("TK item identity must be positive.");
        }
        return get("/api/m/us-2-111/item/" + providerItemId + "?hours=168");
    }

    private Response get(String path) {
        limiter.checkCooldown();
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "WoW Forever Profession Companion/1.0")
                .GET().build();
        try {
            HttpResponse<java.io.InputStream> response =
                    http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream body = response.body()) {
                if (response.statusCode() == 429 || response.statusCode() >= 500) {
                    Instant retryAfter = response.headers().firstValue("Retry-After")
                            .map(this::retryAfter).orElse(null);
                    if (retryAfter != null && retryAfter.isAfter(clock.instant())) {
                        limiter.deferUntil(retryAfter);
                    }
                    boolean rateLimited = response.statusCode() == 429;
                    throw new SyncProviderException(rateLimited
                            ? FailureClassification.RATE_LIMITED : FailureClassification.TRANSIENT,
                            rateLimited ? "TK_RATE_LIMITED" : "TK_TEMPORARILY_UNAVAILABLE", retryAfter);
                }
                if (response.statusCode() == 404) {
                    throw failure(FailureClassification.UNAVAILABLE, "TK_NOT_FOUND");
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw failure(FailureClassification.PERMANENT, "TK_REQUEST_REJECTED");
                }
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw failure(FailureClassification.INVALID_DATA, "TK_RESPONSE_TOO_LARGE");
                }
                JsonNode value = mapper.readTree(bytes);
                if (value == null || !value.isObject()) {
                    throw failure(FailureClassification.INVALID_DATA, "TK_RESPONSE_INVALID");
                }
                return new Response(value, clock.instant());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw failure(FailureClassification.TRANSIENT, "TK_REQUEST_INTERRUPTED");
        } catch (IOException exception) {
            throw failure(FailureClassification.TRANSIENT, "TK_TRANSPORT_FAILED");
        } catch (JacksonException exception) {
            throw failure(FailureClassification.INVALID_DATA, "TK_RESPONSE_INVALID");
        }
    }

    private Instant retryAfter(String value) {
        try {
            long seconds = Long.parseLong(value.strip());
            return seconds < 0 ? null : clock.instant().plusSeconds(seconds);
        } catch (NumberFormatException exception) {
            try {
                return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            } catch (DateTimeParseException invalid) {
                return null;
            }
        } catch (java.time.DateTimeException | ArithmeticException exception) {
            throw failure(FailureClassification.INVALID_DATA, "TK_RETRY_AFTER_INVALID");
        }
    }

    private static SyncProviderException failure(FailureClassification classification, String code) {
        return new SyncProviderException(classification, code, null);
    }

    public record Response(JsonNode value, Instant retrievedAt) {}
}
