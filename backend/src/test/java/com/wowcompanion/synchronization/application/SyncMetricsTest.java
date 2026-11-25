package com.wowcompanion.synchronization.application;

import java.time.Duration;

import com.wowcompanion.synchronization.domain.SyncWorkflow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SyncMetricsTest {
    @Test
    void recordsProviderOutcomesWithOnlyLowCardinalityTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SyncMetrics metrics = new SyncMetrics(registry);

        metrics.recordProviderAttempt(
                SyncWorkflow.CURRENT_MARKET, "SUCCEEDED", Duration.ofMillis(25));

        var counter = registry.get("synchronization.provider.attempts")
                .tag("workflow", "current-market")
                .tag("outcome", "SUCCEEDED")
                .counter();
        var timer = registry.get("synchronization.provider.attempt.duration")
                .tag("workflow", "current-market")
                .tag("outcome", "SUCCEEDED")
                .timer();
        assertEquals(1.0, counter.count());
        assertEquals(1, timer.count());
        assertEquals(25.0, timer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS));
        assertEquals(2, counter.getId().getTags().size());
    }
}
