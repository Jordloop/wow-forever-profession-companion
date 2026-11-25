package com.wowcompanion.market.persistence;

public final class ConflictingMarketObservationException extends RuntimeException {
    public ConflictingMarketObservationException() {
        super("MARKET_OBSERVATION_CONFLICT");
    }
}
