import { describe, expect, it } from 'vitest';
import {
  freshnessStatus,
  INVENTORY_FRESHNESS_INTERVALS,
  parseInventoryFreshnessInterval,
} from './freshness';

describe('inventory freshness', () => {
  const now = new Date('2026-12-05T12:00:00.000Z');
  const day = 24 * 60 * 60 * 1000;

  it('marks records stale at the exact configured interval boundary', () => {
    for (const interval of [1, 3, 7, 14, 30] as const) {
      expect(
        freshnessStatus(new Date(now.getTime() - interval * day + 1).toISOString(), interval, now),
      ).toBe('fresh');
      expect(
        freshnessStatus(new Date(now.getTime() - interval * day).toISOString(), interval, now),
      ).toBe('stale');
    }
  });

  it('keeps missing or invalid timestamps unknown and disables warnings without changing data', () => {
    expect(freshnessStatus(null, 7, now)).toBe('unknown');
    expect(freshnessStatus(undefined, 7, now)).toBe('unknown');
    expect(freshnessStatus('not-a-timestamp', 7, now)).toBe('unknown');
    expect(freshnessStatus('2026-01-01T00:00:00.000Z', 'disabled', now)).toBe('disabled');
    expect(freshnessStatus(null, 'disabled', now)).toBe('unknown');
  });

  it('parses only the supported preference values', () => {
    expect(INVENTORY_FRESHNESS_INTERVALS).toEqual([1, 3, 7, 14, 30, 'disabled']);
    expect(parseInventoryFreshnessInterval('14')).toBe(14);
    expect(parseInventoryFreshnessInterval('disabled')).toBe('disabled');
    expect(parseInventoryFreshnessInterval('2')).toBeNull();
  });
});
