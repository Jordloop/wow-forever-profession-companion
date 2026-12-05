package com.wowcompanion.shared.application;

import java.time.Instant;

public class ExternalServiceException extends ApplicationException {
    private final boolean rateLimited;
    private final Instant retryAfter;

    public ExternalServiceException(String code, boolean rateLimited, Instant retryAfter) {
        super(code, "The external data provider could not complete the request.");
        this.rateLimited = rateLimited;
        this.retryAfter = retryAfter;
    }

    public boolean rateLimited() {
        return rateLimited;
    }

    public Instant retryAfter() {
        return retryAfter;
    }
}
