package com.wowcompanion.synchronization.provider.foreverdb;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class ForeverDbApiClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(ForeverDbApiClient.class);
    static final URI API_BASE_URI = URI.create("https://api.foreverdb.net/api/v1");
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    static final Duration MINIMUM_REQUEST_INTERVAL = Duration.ofSeconds(3);
    static final int MAXIMUM_RESPONSE_BYTES = 8 * 1024 * 1024;
    static final int FREE_DAILY_REQUEST_LIMIT = 5000;
    private static final String USER_AGENT = "WoW Forever Profession Companion/1.0";

    private final ForeverDbProviderProperties properties;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final URI apiBaseUri;
    private final Duration minimumRequestInterval;
    private final Runnable requestBudget;
    private final AtomicInteger dailyRequestCount = new AtomicInteger();
    private LocalDate requestCountDate;
    private long nextRequestNanos;

    public ForeverDbApiClient(
            ForeverDbProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this(properties, httpClient, objectMapper, clock, API_BASE_URI,
                MINIMUM_REQUEST_INTERVAL, null);
    }

    public ForeverDbApiClient(
            ForeverDbProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            Runnable requestBudget) {
        this(properties, httpClient, objectMapper, clock, API_BASE_URI,
                MINIMUM_REQUEST_INTERVAL, requestBudget);
    }

    ForeverDbApiClient(
            ForeverDbProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            URI apiBaseUri,
            Duration minimumRequestInterval) {
        this(properties, httpClient, objectMapper, clock, apiBaseUri,
                minimumRequestInterval, null);
    }

    ForeverDbApiClient(
            ForeverDbProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            URI apiBaseUri,
            Duration minimumRequestInterval,
            Runnable requestBudget) {
        this.properties = properties;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.apiBaseUri = apiBaseUri;
        this.minimumRequestInterval = minimumRequestInterval;
        this.requestBudget = requestBudget;
    }

    public synchronized ApiResponse get(String path, Map<String, String> query) {
        if (!properties.isConfigured()) {
            throw failure(FailureClassification.UNAUTHORIZED, "FOREVERDB_NOT_CONFIGURED");
        }
        URI uri = requestUri(path, query);
        if (requestBudget == null) {
            reserveInMemoryDailyRequest();
        } else {
            requestBudget.run();
        }
        paceRequest();
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("X-API-Key", properties.apiKey())
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<java.io.InputStream> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream body = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    if (response.statusCode() >= 500 && "/items".equals(path)) {
                        String offset = query.get("offset");
                        LOGGER.warn("ForeverDB catalog HTTP failure: endpoint=/api/v1/items offset={} status={}",
                                offset != null && offset.matches("[0-9]{1,6}") ? offset : "unknown",
                                response.statusCode());
                    }
                    throw httpFailure(response.statusCode(),
                            response.headers().firstValue("Retry-After"));
                }
                byte[] bytes = body.readNBytes(MAXIMUM_RESPONSE_BYTES + 1);
                if (bytes.length > MAXIMUM_RESPONSE_BYTES) {
                    throw failure(FailureClassification.INVALID_DATA,
                            "FOREVERDB_RESPONSE_TOO_LARGE");
                }
                JsonNode envelope = objectMapper.readTree(bytes);
                JsonNode data = envelope == null ? null : envelope.get("data");
                JsonNode meta = envelope == null ? null : envelope.get("meta");
                if (envelope == null || !envelope.isObject()
                        || data == null || meta == null || !meta.isObject()) {
                    throw failure(FailureClassification.INVALID_DATA,
                            "FOREVERDB_RESPONSE_ENVELOPE_INVALID");
                }
                return new ApiResponse(data, meta, clock.instant());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw failure(FailureClassification.TRANSIENT, "FOREVERDB_REQUEST_INTERRUPTED");
        } catch (IOException exception) {
            throw failure(FailureClassification.TRANSIENT, "FOREVERDB_TRANSPORT_FAILED");
        } catch (JacksonException exception) {
            throw failure(FailureClassification.INVALID_DATA, "FOREVERDB_RESPONSE_INVALID");
        }
    }

    private synchronized void reserveInMemoryDailyRequest() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!today.equals(requestCountDate)) {
            requestCountDate = today;
            dailyRequestCount.set(0);
        }
        if (dailyRequestCount.incrementAndGet() > FREE_DAILY_REQUEST_LIMIT) {
            dailyRequestCount.decrementAndGet();
            throw failure(FailureClassification.UNAVAILABLE,
                    "FOREVERDB_FREE_DAILY_REQUEST_LIMIT");
        }
    }

    private synchronized void paceRequest() {
        long now = System.nanoTime();
        long waitNanos = nextRequestNanos - now;
        if (waitNanos > 0) {
            try {
                long millis = waitNanos / 1_000_000;
                int nanos = (int) (waitNanos % 1_000_000);
                Thread.sleep(millis, nanos);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw failure(FailureClassification.TRANSIENT,
                        "FOREVERDB_PACING_INTERRUPTED");
            }
        }
        nextRequestNanos = System.nanoTime() + minimumRequestInterval.toNanos();
    }

    private URI requestUri(String path, Map<String, String> query) {
        if (path == null || !path.matches("/[a-z0-9/-]+")) {
            throw failure(FailureClassification.INVALID_DATA, "FOREVERDB_PATH_INVALID");
        }
        StringBuilder value = new StringBuilder(apiBaseUri.toString()).append(path);
        if (!query.isEmpty()) {
            value.append('?');
            boolean first = true;
            for (Map.Entry<String, String> parameter : query.entrySet()) {
                if (!first) {
                    value.append('&');
                }
                value.append(URLEncoder.encode(parameter.getKey(), StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
                first = false;
            }
        }
        try {
            URI uri = URI.create(value.toString());
            if (!apiBaseUri.getScheme().equalsIgnoreCase(uri.getScheme())
                    || !apiBaseUri.getHost().equalsIgnoreCase(uri.getHost())
                    || apiBaseUri.getPort() != uri.getPort()
                    || !uri.getPath().startsWith(apiBaseUri.getPath() + "/")) {
                throw failure(FailureClassification.INVALID_DATA, "FOREVERDB_PATH_INVALID");
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            throw failure(FailureClassification.INVALID_DATA, "FOREVERDB_PATH_INVALID");
        }
    }

    private SyncProviderException httpFailure(int statusCode, Optional<String> retryAfter) {
        if (statusCode == 401 || statusCode == 403) {
            return failure(FailureClassification.UNAUTHORIZED,
                    "FOREVERDB_AUTHORIZATION_FAILED");
        }
        if (statusCode == 402) {
            return failure(FailureClassification.UNAVAILABLE,
                    "FOREVERDB_SUBSCRIPTION_REQUIRED");
        }
        if (statusCode == 408) {
            return failure(FailureClassification.TRANSIENT,
                    "FOREVERDB_REQUEST_TIMEOUT");
        }
        if (statusCode == 404) {
            return failure(FailureClassification.PERMANENT,
                    "FOREVERDB_RECORD_NOT_FOUND");
        }
        if (statusCode == 429) {
            return new SyncProviderException(
                    FailureClassification.RATE_LIMITED,
                    "FOREVERDB_RATE_LIMITED",
                    retryAfter.flatMap(this::parseRetryAfter).orElse(null));
        }
        if (statusCode >= 500) {
            return failure(FailureClassification.TRANSIENT,
                    "FOREVERDB_TEMPORARILY_UNAVAILABLE");
        }
        return failure(FailureClassification.PERMANENT,
                "FOREVERDB_REQUEST_REJECTED");
    }

    private Optional<Instant> parseRetryAfter(String value) {
        try {
            long seconds = Long.parseLong(value);
            return seconds < 0 ? Optional.empty() : Optional.of(clock.instant().plusSeconds(seconds));
        } catch (NumberFormatException | ArithmeticException exception) {
            try {
                return Optional.of(ZonedDateTime.parse(
                        value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            } catch (DateTimeParseException dateException) {
                return Optional.empty();
            }
        }
    }

    private static SyncProviderException failure(
            FailureClassification classification, String code) {
        return new SyncProviderException(classification, code, null);
    }

    public record ApiResponse(JsonNode data, JsonNode meta, Instant retrievedAt) {}
}
