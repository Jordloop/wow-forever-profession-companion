package com.wowcompanion.synchronization.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.synchronization.api.SyncContracts.ExecutionView;
import com.wowcompanion.synchronization.domain.ProviderAvailability;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.SyncRepository.Execution;
import com.wowcompanion.synchronization.persistence.SyncRepository.WorkflowState;
import com.wowcompanion.synchronization.provider.SyncProvider;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SyncServiceTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final MarketScope MARKET = new MarketScope("US", "Normal", "Alliance");

    @Test
    void doesNotScheduleBeforeProviderRetryAfterOrHourlyCadence() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncService service = service(repository);
        Instant retryAfter = NOW.plusSeconds(2 * 3600);
        WorkflowState state = workflowState(
                NOW.minusSeconds(1800),
                NOW.minusSeconds(2 * 3600),
                retryAfter);
        when(repository.workflowState(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.of(state));

        assertTrue(service.schedule(SyncWorkflow.CURRENT_MARKET, MARKET).isEmpty());

        verify(repository, never()).createExecution(any());
    }

    @Test
    void doesNotUseAnOldEligibilityTimeToIgnoreARecentFailedAttempt() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncService service = service(repository);
        WorkflowState state = workflowState(
                NOW.minusSeconds(1800),
                NOW.minusSeconds(2 * 3600),
                NOW.minusSeconds(3600));
        when(repository.workflowState(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.of(state));

        assertTrue(service.schedule(SyncWorkflow.CURRENT_MARKET, MARKET).isEmpty());

        verify(repository, never()).createExecution(any());
    }

    @Test
    void localPollLimitDoesNotStartANewHourlyDelayFromTheRejectedAttempt() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncService service = service(repository);
        WorkflowState state = new WorkflowState(
                SyncWorkflow.CURRENT_MARKET.key(),
                MARKET.key(),
                "DEFERRED_RATE_LIMIT",
                NOW.minusSeconds(30 * 60),
                NOW.minusSeconds(3600),
                NOW.minusSeconds(3600),
                NOW.minusSeconds(3600),
                NOW.minusSeconds(3600),
                NOW.minusSeconds(30),
                "TK_MARKET_POLL_LIMIT",
                "The local hourly market limit delayed this request.",
                "fingerprint",
                false,
                false,
                null);
        when(repository.workflowState(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.of(state));

        assertTrue(service.schedule(SyncWorkflow.CURRENT_MARKET, MARKET).isPresent());
        verify(repository).createExecution(any());
    }

    @Test
    void localPollLimitUsesThePersistedNextEligibleTimeWithoutPriorSuccess() {
        SyncRepository repository = mock(SyncRepository.class);
        SyncService service = service(repository);
        WorkflowState state = new WorkflowState(
                SyncWorkflow.CURRENT_MARKET.key(),
                MARKET.key(),
                "DEFERRED_RATE_LIMIT",
                NOW.minusSeconds(30 * 60),
                null,
                null,
                null,
                null,
                NOW.minusSeconds(1),
                "TK_MARKET_POLL_LIMIT",
                "The local hourly market limit delayed this request.",
                null,
                false,
                false,
                null);
        when(repository.workflowState(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.of(state));

        assertTrue(service.schedule(SyncWorkflow.CURRENT_MARKET, MARKET).isPresent());
        verify(repository).createExecution(any());
    }

    @Test
    void manualRefreshReturnsTheExistingActiveRunInsteadOfCreatingADuplicate() {
        SyncRepository repository = mock(SyncRepository.class);
        Execution active = activeExecution();
        when(repository.activeExecution(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.of(active));

        ExecutionView result = service(repository).trigger("current-market", null);

        assertEquals(active.id(), result.id());
        verify(repository, never()).createExecution(any());
    }

    @Test
    void manualRefreshRecoversTheExistingRunWhenConcurrentCreationWins() {
        SyncRepository repository = mock(SyncRepository.class);
        Execution active = activeExecution();
        when(repository.activeExecution(SyncWorkflow.CURRENT_MARKET, MARKET.key()))
                .thenReturn(Optional.empty(), Optional.of(active));
        doThrow(new DataIntegrityViolationException("active run exists"))
                .when(repository).createExecution(any());

        ExecutionView result = service(repository).trigger("current-market", null);

        assertEquals(active.id(), result.id());
    }

    private static SyncService service(SyncRepository repository) {
        return new SyncService(
                repository,
                new SyncProviderRegistry(List.of(readyMarketProvider())),
                new SyncRetryPolicy(4, 24, 1_000, 60_000),
                CLOCK,
                300,
                1,
                "US",
                "Normal",
                "Alliance");
    }

    private static SyncProvider readyMarketProvider() {
        return new SyncProvider() {
            @Override
            public String providerId() {
                return "TK";
            }

            @Override
            public SyncWorkflow workflow() {
                return SyncWorkflow.CURRENT_MARKET;
            }

            @Override
            public ProviderAvailability availability() {
                return ProviderAvailability.READY;
            }

            @Override
            public com.wowcompanion.synchronization.domain.NormalizedBatch fetch(
                    SyncRequest request, SyncProgress progress) {
                throw new UnsupportedOperationException("The schedule test must not fetch data.");
            }
        };
    }

    private static WorkflowState workflowState(
            Instant lastAttemptAt, Instant lastSuccessAt, Instant nextEligibleAt) {
        return new WorkflowState(
                SyncWorkflow.CURRENT_MARKET.key(),
                MARKET.key(),
                "DEFERRED_RATE_LIMIT",
                lastAttemptAt,
                lastSuccessAt,
                lastSuccessAt,
                lastSuccessAt,
                lastSuccessAt,
                nextEligibleAt,
                "The provider rate limit prevented synchronization.",
                "fingerprint",
                false,
                false);
    }

    private static Execution activeExecution() {
        UUID id = UUID.randomUUID();
        return new Execution(
                id,
                SyncWorkflow.CURRENT_MARKET,
                MARKET.key(),
                SyncTriggerType.MANUAL,
                "TK",
                "correlation-" + id,
                SyncExecutionStatus.RUNNING,
                "FETCHING",
                null,
                null,
                NOW.minusSeconds(5),
                NOW.plusSeconds(300),
                NOW.plusSeconds(3600),
                NOW.minusSeconds(5),
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null);
    }
}
