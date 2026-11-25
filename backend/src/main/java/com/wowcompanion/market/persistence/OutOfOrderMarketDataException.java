package com.wowcompanion.market.persistence;

public final class OutOfOrderMarketDataException extends RuntimeException {
    public OutOfOrderMarketDataException() {
        super("MARKET_OBSERVATION_OUT_OF_ORDER");
    }
}
