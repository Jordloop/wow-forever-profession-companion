import { describe, expect, it } from 'vitest';
import { formatCurrency, formatMissing } from './formatting';

describe('shared display formatting', () => {
  it('distinguishes missing data from known zero', () => {
    expect(formatMissing(null)).toBe('--');
    expect(formatMissing(undefined)).toBe('--');
    expect(formatMissing('')).toBe('--');
    expect(formatMissing(0)).toBe('0');
    expect(formatCurrency(null)).toBe('--');
    expect(formatCurrency(0)).toBe('0c');
  });

  it('omits empty currency denominations', () => {
    expect(formatCurrency(1205)).toBe('12s 5c');
    expect(formatCurrency(5)).toBe('5c');
    expect(formatCurrency(10_205)).toBe('1g 2s 5c');
    expect(formatCurrency(10_000)).toBe('1g');
  });
});
