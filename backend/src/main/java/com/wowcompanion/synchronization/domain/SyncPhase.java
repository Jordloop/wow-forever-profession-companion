package com.wowcompanion.synchronization.domain;

public enum SyncPhase {
    QUEUED,
    FETCHING,
    NORMALIZING,
    VALIDATING,
    STAGING,
    PUBLISHING,
    RETRY_WAIT
}
