package com.wowcompanion.synchronization.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncExecutionStatusTest {
    @Test
    void allowsOnlyExpectedDurableExecutionTransitions() {
        assertTrue(SyncExecutionStatus.QUEUED.canTransitionTo(SyncExecutionStatus.RUNNING));
        assertTrue(SyncExecutionStatus.RUNNING.canTransitionTo(SyncExecutionStatus.RETRY_WAIT));
        assertTrue(SyncExecutionStatus.RETRY_WAIT.canTransitionTo(SyncExecutionStatus.RUNNING));
        assertTrue(SyncExecutionStatus.RUNNING.canTransitionTo(SyncExecutionStatus.SUCCEEDED));
        assertTrue(SyncExecutionStatus.RUNNING.canTransitionTo(SyncExecutionStatus.UNCHANGED));
        assertFalse(SyncExecutionStatus.QUEUED.canTransitionTo(SyncExecutionStatus.SUCCEEDED));
        assertFalse(SyncExecutionStatus.SUCCEEDED.canTransitionTo(SyncExecutionStatus.RUNNING));
        assertTrue(SyncExecutionStatus.INTERRUPTED.isTerminal());
    }
}
