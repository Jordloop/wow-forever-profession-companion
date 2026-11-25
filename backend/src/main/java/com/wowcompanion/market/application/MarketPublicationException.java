package com.wowcompanion.market.application;

public final class MarketPublicationException extends RuntimeException {
    public enum Code {
        OUT_OF_ORDER,
        CONFLICT
    }

    private final Code code;

    public MarketPublicationException(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }

    public boolean isOutOfOrder() {
        return code == Code.OUT_OF_ORDER;
    }
}
