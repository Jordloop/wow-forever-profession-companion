package com.wowcompanion.synchronization.domain;

public enum FailureClassification {
    TRANSIENT,
    RATE_LIMITED,
    UNAUTHORIZED,
    PERMANENT,
    INVALID_DATA,
    UNAVAILABLE
}
