const countFormatter = new Intl.NumberFormat('en-US');

export function formatMissing(value: unknown): string {
  return value === null || value === undefined || value === '' ? '--' : String(value);
}

export function formatCount(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '--';
  return countFormatter.format(value);
}

export function formatCurrency(copper: number | null | undefined): string {
  if (copper == null) return '--';

  const amount = Math.round(Math.abs(copper));
  if (amount === 0) return '0c';

  const denominations: string[] = [];
  const gold = Math.floor(amount / 10_000);
  const silver = Math.floor((amount % 10_000) / 100);
  const remainingCopper = amount % 100;
  if (gold > 0) denominations.push(`${gold}g`);
  if (silver > 0) denominations.push(`${silver}s`);
  if (remainingCopper > 0) denominations.push(`${remainingCopper}c`);

  return `${copper < 0 ? '-' : ''}${denominations.join(' ')}`;
}

export function formatDateTime(value: string | number | null | undefined): string {
  const date = toDate(value);
  if (!date) return '--';

  return new Intl.DateTimeFormat('en-US', {
    month: 'short',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
    hour12: true,
    timeZoneName: 'short',
  }).format(date);
}

export function formatLocalDate(value: string | number): string {
  const date = toDate(value);
  if (!date) return '--';

  return new Intl.DateTimeFormat('en-US', {
    month: 'short',
    day: 'numeric',
  }).format(date);
}

export function formatRelativeTime(
  value: string | number | null | undefined,
  now: number = Date.now(),
): string {
  const date = toDate(value);
  if (!date || !Number.isFinite(now)) return '--';

  const difference = date.getTime() - now;
  const absoluteDifference = Math.abs(difference);
  const formatter = new Intl.RelativeTimeFormat('en-US', { numeric: 'auto' });

  if (absoluteDifference < 60_000) {
    return formatter.format(Math.round(difference / 1_000), 'second');
  }
  if (absoluteDifference < 60 * 60_000) {
    return formatter.format(Math.round(difference / 60_000), 'minute');
  }
  if (absoluteDifference < 24 * 60 * 60_000) {
    return formatter.format(Math.round(difference / (60 * 60_000)), 'hour');
  }
  if (absoluteDifference < 7 * 24 * 60 * 60_000) {
    return formatter.format(Math.round(difference / (24 * 60 * 60_000)), 'day');
  }
  if (absoluteDifference < 30 * 24 * 60 * 60_000) {
    return formatter.format(Math.round(difference / (7 * 24 * 60 * 60_000)), 'week');
  }
  if (absoluteDifference < 365 * 24 * 60 * 60_000) {
    return formatter.format(Math.round(difference / (30 * 24 * 60 * 60_000)), 'month');
  }
  return formatter.format(Math.round(difference / (365 * 24 * 60 * 60_000)), 'year');
}

function toDate(value: string | number | null | undefined): Date | null {
  if (value == null || value === '') return null;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}
