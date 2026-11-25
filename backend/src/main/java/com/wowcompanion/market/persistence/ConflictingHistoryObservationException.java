package com.wowcompanion.market.persistence;

public final class ConflictingHistoryObservationException extends RuntimeException {
    public ConflictingHistoryObservationException() {
        super("MARKET_HISTORY_OBSERVATION_CONFLICT");
    }
}
