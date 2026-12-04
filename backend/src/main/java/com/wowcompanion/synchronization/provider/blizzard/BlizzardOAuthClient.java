package com.wowcompanion.synchronization.provider.blizzard;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;

public final class BlizzardOAuthClient {
    private static final URI TOKEN_ENDPOINT = URI.create("https://oauth.battle.net/token");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final BlizzardProviderProperties properties;
    private final URI tokenEndpoint;
    private volatile CachedToken cachedToken;

    public BlizzardOAuthClient(
            BlizzardProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this(properties, httpClient, objectMapper, clock, TOKEN_ENDPOINT);
    }

    BlizzardOAuthClient(
            BlizzardProviderProperties properties,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            URI tokenEndpoint) {
        this.properties = properties;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.tokenEndpoint = tokenEndpoint;
    }

    public String accessToken() {
        Instant now = clock.instant();
        CachedToken current = cachedToken;
        if (current != null && now.isBefore(current.refreshAt())) {
            return current.value();
        }
        synchronized (this) {
            now = clock.instant();
            current = cachedToken;
            if (current != null && now.isBefore(current.refreshAt())) {
                return current.value();
            }
            return requestToken(now);
        }
    }

    private String requestToken(Instant now) {
        if (!properties.isConfigured()) {
            throw new SyncProviderException(
                    FailureClassification.UNAUTHORIZED,
                    "BLIZZARD_CREDENTIALS_NOT_CONFIGURED",
                    null);
        }

        String credentialPair = properties.clientId() + ":" + properties.clientSecret();
        String authorization = Base64.getEncoder()
                .encodeToString(credentialPair.getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(tokenEndpoint)
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Basic " + authorization)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "grant_type=client_credentials", StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = send(request, "OAUTH");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw BlizzardHttpResponses.failure(
                    response.statusCode(),
                    "OAUTH",
                    response.headers().firstValue("Retry-After"),
                    clock);
        }

        JsonNode payload = readJson(response.body(), "BLIZZARD_OAUTH_RESPONSE_INVALID");
        String value = text(payload.get("access_token"));
        String tokenType = text(payload.get("token_type"));
        JsonNode expiresInNode = payload.get("expires_in");
        if (value == null || tokenType == null || !tokenType.equalsIgnoreCase("bearer")
                || expiresInNode == null || !expiresInNode.isIntegralNumber()
                || !expiresInNode.canConvertToLong()) {
            throw invalidResponse();
        }
        long expiresIn = expiresInNode.longValue();
        if (expiresIn < 1) {
            throw invalidResponse();
        }

        long refreshSkewSeconds = Math.min(60, expiresIn / 10);
        Instant refreshAt;
        try {
            refreshAt = now.plusSeconds(expiresIn - refreshSkewSeconds);
        } catch (DateTimeException | ArithmeticException exception) {
            throw invalidResponse();
        }
        cachedToken = new CachedToken(value, refreshAt);
        return value;
    }

    private HttpResponse<String> send(HttpRequest request, String operation) {
        try {
            return httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_" + operation + "_REQUEST_INTERRUPTED",
                    null);
        } catch (IOException exception) {
            throw new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_" + operation + "_TRANSPORT_FAILED",
                    null);
        }
    }

    private JsonNode readJson(String body, String errorCode) {
        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw invalidResponse(errorCode);
        }
        if (payload == null || !payload.isObject()) {
            throw invalidResponse(errorCode);
        }
        return payload;
    }

    private static String text(JsonNode value) {
        return value != null && value.isString() && !value.stringValue().isBlank()
                ? value.stringValue()
                : null;
    }

    private static SyncProviderException invalidResponse() {
        return invalidResponse("BLIZZARD_OAUTH_RESPONSE_INVALID");
    }

    private static SyncProviderException invalidResponse(String errorCode) {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                errorCode,
                null);
    }

    private record CachedToken(String value, Instant refreshAt) {}
}
