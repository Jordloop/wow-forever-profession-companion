package com.wowcompanion.synchronization.application;

import java.time.Instant;

import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncRetryPolicyTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(3600);

    private final SyncRetryPolicy policy = new SyncRetryPolicy(4, 1, 1_000, 60_000);

    @Test
    void neverSchedulesBeforeProviderRetryAfter() {
        Instant retryAfter = NOW.plusSeconds(300);

        SyncRetryPolicy.Decision decision = policy.decide(
                new SyncProviderException(FailureClassification.RATE_LIMITED, "HTTP_429", retryAfter),
                1,
                NOW,
                DEADLINE);

        assertTrue(decision.retry());
        assertFalse(decision.nextAttemptAt().isBefore(retryAfter));
    }

    @Test
    void explicitlyDefersWhenRetryAfterExceedsExecutionWindow() {
        SyncRetryPolicy.Decision decision = policy.decide(
                new SyncProviderException(
                        FailureClassification.RATE_LIMITED,
                        "HTTP_429",
                        DEADLINE.plusSeconds(1)),
                1,
                NOW,
                DEADLINE);

        assertFalse(decision.retry());
        assertEquals(SyncExecutionStatus.DEFERRED_RATE_LIMIT, decision.terminalStatus());
        assertEquals("RETRY_AFTER_EXCEEDS_EXECUTION_WINDOW", decision.failureCode());
    }

    @Test
    void doesNotRetryForeverDbRateLimits() {
        SyncRetryPolicy.Decision decision = policy.decide(
                new SyncProviderException(
                        FailureClassification.RATE_LIMITED,
                        "FOREVERDB_RATE_LIMITED",
                        NOW.plusSeconds(60)),
                1,
                NOW,
                DEADLINE);

        assertFalse(decision.retry());
        assertEquals(SyncExecutionStatus.DEFERRED_RATE_LIMIT, decision.terminalStatus());
        assertEquals("FOREVERDB_RATE_LIMITED", decision.failureCode());
    }

    @Test
    void doesNotAutomaticallyRetryTkFailures() {
        var rateLimited = policy.decide(
                new SyncProviderException(FailureClassification.RATE_LIMITED,
                        "TK_RATE_LIMITED", NOW.plusSeconds(60)), 1, NOW, DEADLINE);
        assertFalse(rateLimited.retry());
        assertEquals(SyncExecutionStatus.DEFERRED_RATE_LIMIT, rateLimited.terminalStatus());
        var transientFailure = policy.decide(
                new SyncProviderException(FailureClassification.TRANSIENT,
                        "TK_TRANSPORT_FAILED", null), 1, NOW, DEADLINE);
        assertFalse(transientFailure.retry());
        assertEquals(SyncExecutionStatus.FAILED_PERMANENT, transientFailure.terminalStatus());
    }

    @Test
    void doesNotRetryForeverDbTransportOrTimeoutFailuresButRetainsOtherProviderRetries() {
        for (String code : new String[] {
                "FOREVERDB_TRANSPORT_FAILED",
                "FOREVERDB_REQUEST_TIMEOUT",
                "FOREVERDB_TEMPORARILY_UNAVAILABLE"}) {
            SyncRetryPolicy.Decision foreverDb = policy.decide(
                    new SyncProviderException(FailureClassification.TRANSIENT, code, null),
                    1,
                    NOW,
                    DEADLINE);

            assertFalse(foreverDb.retry(), code);
            assertEquals(SyncExecutionStatus.FAILED_PERMANENT, foreverDb.terminalStatus(), code);
            assertEquals("Automatic retries are disabled for ForeverDB requests.",
                    foreverDb.safeFailureReason(), code);
        }

        SyncRetryPolicy.Decision otherProvider = policy.decide(
                new SyncProviderException(FailureClassification.TRANSIENT, "BLIZZARD_TIMEOUT", null),
                1,
                NOW,
                DEADLINE);

        assertTrue(otherProvider.retry());
    }

    @Test
    void doesNotRetryPermanentOrUnauthorizedFailures() {
        SyncRetryPolicy.Decision permanent = policy.decide(
                new SyncProviderException(FailureClassification.PERMANENT, "BAD_REQUEST", null),
                1,
                NOW,
                DEADLINE);
        SyncRetryPolicy.Decision unauthorized = policy.decide(
                new SyncProviderException(FailureClassification.UNAUTHORIZED, "AUTH_FAILED", null),
                1,
                NOW,
                DEADLINE);

        assertFalse(permanent.retry());
        assertEquals(SyncExecutionStatus.FAILED_PERMANENT, permanent.terminalStatus());
        assertFalse(unauthorized.retry());
        assertEquals(SyncExecutionStatus.BLOCKED, unauthorized.terminalStatus());
    }
}
