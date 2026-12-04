package com.wowcompanion.synchronization.provider.blizzard;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;

final class MutableClock extends Clock {
    private Instant instant;

    MutableClock(Instant instant) {
        this.instant = Objects.requireNonNull(instant);
    }

    void setInstant(Instant instant) {
        this.instant = Objects.requireNonNull(instant);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return instant;
    }
}
