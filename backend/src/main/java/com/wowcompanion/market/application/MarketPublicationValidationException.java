package com.wowcompanion.market.application;

public final class MarketPublicationValidationException extends RuntimeException {
    private final String code;

    public MarketPublicationValidationException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
