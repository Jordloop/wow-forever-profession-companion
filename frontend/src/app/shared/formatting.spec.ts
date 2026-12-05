import { describe, expect, it } from 'vitest';
import {
  formatCurrency,
  formatCount,
  formatDateTime,
  formatLocalDate,
  formatMissing,
  formatRelativeTime,
} from './formatting';

describe('shared display formatting', () => {
  it('distinguishes missing data from known zero', () => {
    expect(formatMissing(null)).toBe('--');
    expect(formatMissing(undefined)).toBe('--');
    expect(formatMissing('')).toBe('--');
    expect(formatMissing(0)).toBe('0');
    expect(formatCurrency(null)).toBe('--');
    expect(formatCurrency(0)).toBe('0c');
    expect(formatCount(0)).toBe('0');
    expect(formatCount(null)).toBe('--');
  });

  it('formats large counts with comma separators', () => {
    expect(formatCount(7485)).toBe('7,485');
  });

  it('omits empty currency denominations', () => {
    expect(formatCurrency(1205)).toBe('12s 5c');
    expect(formatCurrency(5)).toBe('5c');
    expect(formatCurrency(10_205)).toBe('1g 2s 5c');
    expect(formatCurrency(10_000)).toBe('1g');
  });

  it('formats timestamps in the local timezone with a 12-hour clock', () => {
    const timestamp = '2026-01-08T00:00:00Z';
    const expected = new Intl.DateTimeFormat('en-US', {
      month: 'short',
      day: 'numeric',
      hour: 'numeric',
      minute: '2-digit',
      hour12: true,
      timeZoneName: 'short',
    }).format(new Date(timestamp));

    expect(formatDateTime(timestamp)).toBe(expected);
    expect(formatLocalDate(timestamp)).toBe(
      new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric' }).format(
        new Date(timestamp),
      ),
    );
    expect(formatDateTime('invalid')).toBe('--');
  });

  it('formats relative freshness without changing the source timestamp', () => {
    const now = Date.parse('2026-01-08T12:00:00Z');

    expect(formatRelativeTime('2026-01-08T00:00:00Z', now)).toBe('12 hours ago');
    expect(formatRelativeTime('2026-01-09T12:00:00Z', now)).toBe('tomorrow');
    expect(formatRelativeTime(null, now)).toBe('--');
  });
});
