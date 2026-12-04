package com.wowcompanion.synchronization.provider.blizzard;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;

final class BlizzardHttpResponses {
    private BlizzardHttpResponses() {}

    static SyncProviderException failure(
            int statusCode, String operation, Optional<String> retryAfter, Clock clock) {
        if (statusCode == 401 || statusCode == 403) {
            return new SyncProviderException(
                    FailureClassification.UNAUTHORIZED,
                    "BLIZZARD_" + operation + "_UNAUTHORIZED",
                    null);
        }
        if (statusCode == 408) {
            return new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_" + operation + "_REQUEST_TIMEOUT",
                    null);
        }
        if (statusCode == 429) {
            return new SyncProviderException(
                    FailureClassification.RATE_LIMITED,
                    "BLIZZARD_" + operation + "_RATE_LIMITED",
                    retryAfter.flatMap(value -> parseRetryAfter(value, clock)).orElse(null));
        }
        if (statusCode >= 500) {
            return new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_" + operation + "_TEMPORARILY_UNAVAILABLE",
                    statusCode == 503
                            ? retryAfter.flatMap(value -> parseRetryAfter(value, clock)).orElse(null)
                            : null);
        }
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_" + operation + "_REQUEST_REJECTED",
                null);
    }

    static Optional<Instant> lastModified(Optional<String> header) {
        return header.flatMap(BlizzardHttpResponses::parseHttpDate);
    }

    static boolean sourceCached(Optional<String> ageHeader) {
        if (ageHeader.isEmpty()) {
            return false;
        }
        try {
            if (Long.parseLong(ageHeader.get()) < 0) {
                throw invalidCacheMetadata();
            }
            return true;
        } catch (NumberFormatException exception) {
            throw invalidCacheMetadata();
        }
    }

    private static SyncProviderException invalidCacheMetadata() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_CATALOG_CACHE_METADATA_INVALID",
                null);
    }

    private static Optional<Instant> parseRetryAfter(String value, Clock clock) {
        try {
            long seconds = Long.parseLong(value);
            return seconds < 0 ? Optional.empty() : Optional.of(clock.instant().plusSeconds(seconds));
        } catch (NumberFormatException | ArithmeticException | DateTimeException exception) {
            return parseHttpDate(value);
        }
    }

    private static Optional<Instant> parseHttpDate(String value) {
        try {
            return Optional.of(ZonedDateTime.parse(
                    value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeParseException exception) {
            return Optional.empty();
        }
    }
}
