export const INVENTORY_FRESHNESS_INTERVALS = [1, 3, 7, 14, 30, 'disabled'] as const;

export type InventoryFreshnessInterval = (typeof INVENTORY_FRESHNESS_INTERVALS)[number];
export type FreshnessStatus = 'unknown' | 'fresh' | 'stale' | 'disabled';

const DAY_IN_MILLISECONDS = 24 * 60 * 60 * 1000;

export function isInventoryFreshnessInterval(value: unknown): value is InventoryFreshnessInterval {
  return INVENTORY_FRESHNESS_INTERVALS.some((interval) => interval === value);
}

export function parseInventoryFreshnessInterval(
  value: string | null,
): InventoryFreshnessInterval | null {
  if (value === null) return null;
  for (const interval of INVENTORY_FRESHNESS_INTERVALS) {
    if (String(interval) === value) return interval;
  }
  return null;
}

export function freshnessStatus(
  updatedAt: string | null | undefined,
  interval: InventoryFreshnessInterval,
  now: Date = new Date(),
): FreshnessStatus {
  if (!updatedAt) return 'unknown';
  const updatedAtMilliseconds = Date.parse(updatedAt);
  if (!Number.isFinite(updatedAtMilliseconds)) return 'unknown';
  if (interval === 'disabled') return 'disabled';
  return now.getTime() - updatedAtMilliseconds >= interval * DAY_IN_MILLISECONDS
    ? 'stale'
    : 'fresh';
}
