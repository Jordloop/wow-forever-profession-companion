package com.wowcompanion.synchronization.domain;

import java.time.Instant;

public final class SyncProviderException extends RuntimeException {
    private final FailureClassification classification;
    private final String code;
    private final Instant retryAfter;

    public SyncProviderException(
            FailureClassification classification,
            String code,
            Instant retryAfter) {
        super(code);
        this.classification = classification;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public FailureClassification classification() {
        return classification;
    }

    public String code() {
        return code;
    }

    public Instant retryAfter() {
        return retryAfter;
    }
}
