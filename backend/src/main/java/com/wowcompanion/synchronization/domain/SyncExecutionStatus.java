package com.wowcompanion.synchronization.domain;

import java.util.EnumSet;
import java.util.Set;

public enum SyncExecutionStatus {
    QUEUED,
    RUNNING,
    RETRY_WAIT,
    SUCCEEDED,
    UNCHANGED,
    SUPERSEDED,
    BLOCKED,
    FAILED_PERMANENT,
    FAILED_RETRY_EXHAUSTED,
    DEFERRED_RATE_LIMIT,
    INTERRUPTED,
    REJECTED_CAPACITY,
    QUEUE_EXPIRED;

    private static final Set<SyncExecutionStatus> TERMINAL =
            EnumSet.of(SUCCEEDED, UNCHANGED, SUPERSEDED, BLOCKED, FAILED_PERMANENT,
                    FAILED_RETRY_EXHAUSTED, DEFERRED_RATE_LIMIT, INTERRUPTED,
                    REJECTED_CAPACITY, QUEUE_EXPIRED);

    public boolean isTerminal() {
        return TERMINAL.contains(this);
    }

    public boolean canTransitionTo(SyncExecutionStatus next) {
        return switch (this) {
            case QUEUED -> EnumSet.of(RUNNING, BLOCKED, REJECTED_CAPACITY, QUEUE_EXPIRED,
                    FAILED_PERMANENT, INTERRUPTED).contains(next);
            case RUNNING -> EnumSet.of(RETRY_WAIT, SUCCEEDED, UNCHANGED, SUPERSEDED,
                    BLOCKED, FAILED_PERMANENT, FAILED_RETRY_EXHAUSTED,
                    DEFERRED_RATE_LIMIT, INTERRUPTED).contains(next);
            case RETRY_WAIT -> EnumSet.of(QUEUED, RUNNING, DEFERRED_RATE_LIMIT,
                    FAILED_RETRY_EXHAUSTED, INTERRUPTED).contains(next);
            default -> false;
        };
    }
}
