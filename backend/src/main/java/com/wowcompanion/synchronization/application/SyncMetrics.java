package com.wowcompanion.synchronization.application;

import java.time.Duration;

import com.wowcompanion.synchronization.domain.SyncWorkflow;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

@Component
public class SyncMetrics {
    private final MeterRegistry registry;

    public SyncMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordProviderAttempt(SyncWorkflow workflow, String outcome, Duration duration) {
        Counter.builder("synchronization.provider.attempts")
                .tag("workflow", workflow.key())
                .tag("outcome", outcome)
                .register(registry)
                .increment();
        Timer.builder("synchronization.provider.attempt.duration")
                .tag("workflow", workflow.key())
                .tag("outcome", outcome)
                .register(registry)
                .record(duration.isNegative() ? Duration.ZERO : duration);
    }
}
