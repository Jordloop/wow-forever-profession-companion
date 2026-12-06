import { describe, expect, it } from 'vitest';
import { SyncExecution, SyncWorkflowStatus } from './api.service';
import { currentMarketMessage } from './current-market-message';

const publishedAt = '2026-12-05T05:38:19Z';

function workflow(overrides: Partial<SyncWorkflowStatus> = {}): SyncWorkflowStatus {
  return {
    workflow: 'current-market',
    datasetKey: 'US|Normal|Alliance',
    provider: 'TK',
    availability: 'NOT_CONFIGURED',
    status: 'SUCCEEDED',
    phase: null,
    progressCurrent: null,
    progressTotal: null,
    activeExecutionId: null,
    lastAttemptAt: publishedAt,
    lastSuccessAt: publishedAt,
    observedAt: '2026-12-05T05:05:00Z',
    retrievedAt: publishedAt,
    publishedAt,
    nextEligibleAt: '2026-12-05T05:53:19Z',
    contentFingerprint: null,
    cached: false,
    failureReason: null,
    coverage: null,
    ...overrides,
  };
}

function run(overrides: Partial<SyncExecution> = {}): SyncExecution {
  return {
    id: 'run-1',
    workflow: 'current-market',
    datasetKey: 'US|Normal|Alliance',
    triggerType: 'MANUAL',
    provider: 'TK',
    correlationId: 'diagnostic-1',
    status: 'INTERRUPTED',
    phase: 'COMPLETE',
    progressCurrent: null,
    progressTotal: null,
    queuedAt: publishedAt,
    startedAt: publishedAt,
    completedAt: publishedAt,
    nextAttemptAt: null,
    sourceObservedAt: null,
    retrievedAt: null,
    publishedAt: null,
    cached: false,
    failureCode: 'WORKER_ABANDONED',
    failureReason: 'The worker stopped unexpectedly.',
    coverage: null,
    ...overrides,
  };
}

describe('current market status message', () => {
  it('distinguishes cached data from unavailable synchronization', () => {
    const message = currentMarketMessage(workflow(), null, null, Date.parse(publishedAt));
    expect(message).toContain('Cached market data is available');
    expect(message).toContain('synchronization is unavailable');
    expect(message).not.toContain('No current-market provider is configured');
  });

  it('warns when the existing workflow eligibility time has passed', () => {
    const message = currentMarketMessage(
      workflow({ availability: 'UNAVAILABLE' }),
      null,
      null,
      Date.parse('2026-12-05T06:00:00Z'),
    );
    expect(message).toContain('may be stale');
    expect(message).toContain('Last source observation');
  });

  it('distinguishes missing cached data from a provider that is not configured', () => {
    const message = currentMarketMessage(
      workflow({
        status: 'NOT_RUN',
        availability: 'NOT_CONFIGURED',
        lastSuccessAt: null,
        publishedAt: null,
        observedAt: null,
        retrievedAt: null,
        nextEligibleAt: null,
      }),
      null,
      null,
    );
    expect(message).toContain('No cached market data is available');
    expect(message).toContain('not configured');
  });

  it('reports an active synchronization without hiding the retained publication', () => {
    expect(
      currentMarketMessage(workflow({ status: 'RUNNING', activeExecutionId: 'run-1' }), null, null),
    ).toContain('previously published market data remains available');
  });

  it('keeps stale context visible while synchronization is active', () => {
    const message = currentMarketMessage(
      workflow({
        status: 'RUNNING',
        activeExecutionId: 'run-1',
        availability: 'READY',
      }),
      null,
      null,
      Date.parse('2026-12-05T06:00:00Z'),
    );
    expect(message).toContain('in progress');
    expect(message).toContain('may be stale');
  });

  it('reports a failed synchronization while retaining previously published data', () => {
    const message = currentMarketMessage(
      workflow({
        status: 'INTERRUPTED',
        failureReason: 'The worker stopped unexpectedly.',
      }),
      run(),
      null,
    );
    expect(message).toContain('synchronization failed');
    expect(message).toContain('Previously published market data remains available');
    expect(message).toContain('The worker stopped unexpectedly.');
  });

  it('distinguishes local hourly pacing from a provider rate-limit response', () => {
    const message = currentMarketMessage(
      workflow({ status: 'DEFERRED_RATE_LIMIT' }),
      run({
        status: 'DEFERRED_RATE_LIMIT',
        failureCode: 'TK_MARKET_POLL_LIMIT',
      }),
      null,
    );
    expect(message).toContain('this app');
    expect(message).toContain('no provider request was sent');
    expect(message).toContain('Previously published market data remains available');
    expect(message).not.toContain('The provider rate limit prevented synchronization');
  });

  it('reports a failed request without implying cached data was lost', () => {
    const message = currentMarketMessage(
      workflow(),
      null,
      'The synchronization request failed.',
      Date.parse(publishedAt),
    );
    expect(message).toContain('The synchronization request failed.');
    expect(message).toContain('Previously published market data remains available.');
  });

  it('does not infer cache availability when synchronization status is missing', () => {
    expect(currentMarketMessage(null, null, null)).toContain('cached data availability is unknown');
  });
});
