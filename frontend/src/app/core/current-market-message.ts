import { SyncExecution, SyncWorkflowStatus } from './api.service';
import { formatDateTime, formatRelativeTime } from '../shared/formatting';

const ACTIVE_STATUSES = new Set(['QUEUED', 'RUNNING', 'RETRY_WAIT']);
const FAILURE_STATUSES = new Set([
  'BLOCKED',
  'DEFERRED_RATE_LIMIT',
  'FAILED_PERMANENT',
  'FAILED_RETRY_EXHAUSTED',
  'INTERRUPTED',
  'QUEUE_EXPIRED',
  'REJECTED_CAPACITY',
]);

export function currentMarketMessage(
  status: SyncWorkflowStatus | null,
  latestRun: SyncExecution | null,
  actionError: string | null,
  now = Date.now(),
): string {
  if (!status) {
    return actionError
      ? `${actionError} Cached data availability is unknown.`
      : 'Market status is unavailable; cached data availability is unknown.';
  }

  const cached = status.publishedAt !== null || status.lastSuccessAt !== null;
  const timestamp = status.observedAt ?? status.publishedAt ?? status.lastSuccessAt;
  const timestampLabel = timestamp
    ? `Last source observation ${formatDateTime(timestamp)} (${formatRelativeTime(timestamp)}).`
    : '';
  if (latestRun?.failureCode === 'TK_MARKET_POLL_LIMIT') {
    const retryAt = status.nextEligibleAt
      ? ` The next request is eligible after ${formatDateTime(status.nextEligibleAt)}.`
      : '';
    const retained = cached
      ? ' Previously published market data remains available.'
      : ' No cached market data is available.';
    return `Refresh was deferred by this app's per-market hourly request limit; no provider request was sent.${retained}${retryAt}`;
  }
  if (actionError) {
    return cached
      ? `${actionError} Previously published market data remains available. ${timestampLabel}`.trim()
      : `${actionError} No cached market data is available.`.trim();
  }
  const refreshDue =
    cached &&
    status.nextEligibleAt !== null &&
    Number.isFinite(Date.parse(status.nextEligibleAt)) &&
    Date.parse(status.nextEligibleAt) <= now;
  const active = ACTIVE_STATUSES.has(status.status);
  if (active) {
    return cached
      ? `Current-market synchronization is in progress; previously published market data remains available${
          refreshDue ? ' and may be stale' : ''
        }.`
      : 'Current-market synchronization is in progress; no cached market data is available yet.';
  }

  const failed =
    FAILURE_STATUSES.has(status.status) ||
    (status.status === 'NOT_RUN' && latestRun !== null && FAILURE_STATUSES.has(latestRun.status));
  if (failed) {
    const reason =
      status.failureReason ?? (status.status === 'NOT_RUN' ? latestRun?.failureReason : null);
    const availability = status.availability === 'READY' ? '' : ' Synchronization is unavailable.';
    const retained = cached
      ? ' Previously published market data remains available.'
      : ' No cached market data is available.';
    return `Current-market synchronization failed.${retained}${availability}${
      reason ? ` ${reason}` : ''
    }`;
  }

  if (!cached) {
    return status.availability === 'READY'
      ? 'No cached market data is available yet; synchronization is ready.'
      : `No cached market data is available; synchronization is ${availabilityLabel(status.availability).toLowerCase()}.`;
  }

  if (status.availability !== 'READY') {
    return refreshDue
      ? `Cached market data may be stale; synchronization is unavailable. ${timestampLabel}`.trim()
      : `Cached market data is available; synchronization is unavailable. ${timestampLabel}`.trim();
  }
  if (refreshDue) {
    return `Cached market data may be stale; refresh is due. ${timestampLabel}`.trim();
  }
  return `Cached market data is available. ${timestampLabel}`.trim();
}

function availabilityLabel(availability: string): string {
  return (
    {
      NOT_CONFIGURED: 'not configured',
      UNAVAILABLE: 'unavailable',
      UNAUTHORIZED: 'authorization required',
    }[availability] ?? 'not ready'
  );
}
