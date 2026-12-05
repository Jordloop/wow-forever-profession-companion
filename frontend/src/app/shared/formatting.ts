export function formatMissing(value: unknown): string {
  return value === null || value === undefined || value === '' ? '--' : String(value);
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
