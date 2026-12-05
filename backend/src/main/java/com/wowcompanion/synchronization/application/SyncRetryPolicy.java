package com.wowcompanion.synchronization.application;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SyncRetryPolicy {
    public record Decision(
            boolean retry,
            SyncExecutionStatus terminalStatus,
            Instant nextAttemptAt,
            String failureCode,
            String safeFailureReason) {}

    private final int maximumAttempts;
    private final Duration maximumExecutionWindow;
    private final Duration baseBackoff;
    private final Duration maximumBackoff;

    public SyncRetryPolicy(
            @Value("${app.synchronization.maximum-attempts:4}") int maximumAttempts,
            @Value("${app.synchronization.maximum-execution-hours:24}") long maximumExecutionHours,
            @Value("${app.synchronization.retry-base-millis:1000}") long retryBaseMillis,
            @Value("${app.synchronization.retry-maximum-millis:60000}") long retryMaximumMillis) {
        if (maximumAttempts < 1 || maximumExecutionHours < 1
                || retryBaseMillis < 1 || retryMaximumMillis < retryBaseMillis) {
            throw new IllegalArgumentException("Synchronization retry limits are invalid.");
        }
        this.maximumAttempts = maximumAttempts;
        this.maximumExecutionWindow = Duration.ofHours(maximumExecutionHours);
        this.baseBackoff = Duration.ofMillis(retryBaseMillis);
        this.maximumBackoff = Duration.ofMillis(retryMaximumMillis);
    }

    public Decision decide(
            SyncProviderException exception,
            int attemptNumber,
            Instant now,
            Instant executionDeadlineAt) {
        FailureClassification classification = exception.classification();
        if (classification == FailureClassification.UNAUTHORIZED
                || classification == FailureClassification.UNAVAILABLE) {
            return terminal(SyncExecutionStatus.BLOCKED,
                    safeCode(exception.code()), safeReason(classification));
        }

        if (classification == FailureClassification.RATE_LIMITED
                && ("FOREVERDB_RATE_LIMITED".equals(exception.code())
                    || exception.code() != null && exception.code().startsWith("TK_"))) {
            return terminal(SyncExecutionStatus.DEFERRED_RATE_LIMIT,
                    safeCode(exception.code()), safeReason(classification));
        }

        if (classification == FailureClassification.TRANSIENT
                && exception.code() != null
                && (exception.code().startsWith("FOREVERDB_")
                    || exception.code().startsWith("TK_"))) {
            return terminal(SyncExecutionStatus.FAILED_PERMANENT,
                    safeCode(exception.code()),
                    exception.code().startsWith("FOREVERDB_")
                            ? "Automatic retries are disabled for ForeverDB requests."
                            : "Automatic retries are disabled for TK requests.");
        }

        if (classification != FailureClassification.TRANSIENT
                && classification != FailureClassification.RATE_LIMITED) {
            return terminal(SyncExecutionStatus.FAILED_PERMANENT,
                    safeCode(exception.code()), safeReason(classification));
        }

        Instant windowEnd = executionDeadlineAt;
        Instant retryAfter = exception.retryAfter();
        if (classification == FailureClassification.RATE_LIMITED
                && retryAfter != null && retryAfter.isAfter(windowEnd)) {
            return terminal(SyncExecutionStatus.DEFERRED_RATE_LIMIT,
                    "RETRY_AFTER_EXCEEDS_EXECUTION_WINDOW",
                    "The provider requested a retry delay beyond this execution window.");
        }
        if (attemptNumber >= maximumAttempts) {
            return terminal(SyncExecutionStatus.FAILED_RETRY_EXHAUSTED,
                    safeCode(exception.code()),
                    "The synchronization retry limit was reached.");
        }

        Instant backoffAt = now.plus(jitteredBackoff(attemptNumber));
        Instant nextAttemptAt = retryAfter == null || retryAfter.isBefore(backoffAt)
                ? backoffAt
                : retryAfter;
        if (nextAttemptAt.isAfter(windowEnd)) {
            if (classification == FailureClassification.RATE_LIMITED && retryAfter != null) {
                return terminal(SyncExecutionStatus.DEFERRED_RATE_LIMIT,
                        "RETRY_AFTER_EXCEEDS_EXECUTION_WINDOW",
                        "The provider requested a retry delay beyond this execution window.");
            }
            return terminal(SyncExecutionStatus.FAILED_RETRY_EXHAUSTED,
                    safeCode(exception.code()),
                    "The synchronization retry window was exhausted.");
        }
        return new Decision(
                true,
                null,
                nextAttemptAt,
                safeCode(exception.code()),
                safeReason(classification));
    }

    public Instant executionDeadlineFor(Instant queuedAt) {
        return queuedAt.plus(maximumExecutionWindow);
    }

    private Duration jitteredBackoff(int attemptNumber) {
        int exponent = Math.min(Math.max(attemptNumber - 1, 0), 30);
        long exponentialMillis;
        try {
            exponentialMillis = Math.multiplyExact(baseBackoff.toMillis(), 1L << exponent);
        } catch (ArithmeticException exception) {
            exponentialMillis = maximumBackoff.toMillis();
        }
        long cappedMillis = Math.min(exponentialMillis, maximumBackoff.toMillis());
        long lowerBound = Math.max(1, cappedMillis / 2);
        long jitteredMillis = ThreadLocalRandom.current()
                .nextLong(lowerBound, cappedMillis + 1);
        return Duration.ofMillis(jitteredMillis);
    }

    private static Decision terminal(
            SyncExecutionStatus status, String code, String safeReason) {
        return new Decision(false, status, null, code, safeReason);
    }

    private static String safeCode(String code) {
        if (code != null && code.matches("[A-Z0-9_]{1,64}")) {
            return code;
        }
        return "PROVIDER_FAILURE";
    }

    public static String safeReason(FailureClassification classification) {
        return switch (classification) {
            case TRANSIENT -> "The operation failed temporarily.";
            case RATE_LIMITED -> "The provider rate limit prevented synchronization.";
            case UNAUTHORIZED -> "The provider rejected the configured authorization.";
            case PERMANENT -> "The operation failed and will not be retried.";
            case INVALID_DATA -> "The provider returned data that failed validation.";
            case UNAVAILABLE -> "The provider is currently unavailable.";
        };
    }
}
