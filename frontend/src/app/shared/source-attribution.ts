import { Component, input } from '@angular/core';
import type { ProviderSource } from '../core/api.service';

export type DataSource = 'foreverdb' | 'blizzard' | 'tk';
type SourceEvidence = { provider?: string | null; provenance?: string | null };

export function sourceAttribution(
  provider: string | null | undefined,
  provenance?: string | null,
): readonly DataSource[] {
  const marker = provenance?.toUpperCase() ?? '';
  if (marker.includes('SYNTHETIC') || marker.includes('UX REVIEW FIXTURE')) return [];
  const result: DataSource[] = [];
  if (provider?.toUpperCase() === 'FOREVERDB' || marker.includes('FOREVERDB')) {
    result.push('foreverdb');
  }
  if (provider?.toUpperCase() === 'TK' || marker.includes('AUCTION HOUSE TK')) {
    result.push('tk');
  }
  return result;
}

export function sourceAttributionForSources(
  sources: readonly SourceEvidence[],
): readonly DataSource[] {
  return [
    ...new Set(sources.flatMap((source) => sourceAttribution(source.provider, source.provenance))),
  ];
}

export function sourceAttributionForValue(
  sources: readonly (SourceEvidence & { value: unknown })[],
  value: unknown,
): readonly DataSource[] {
  return sourceAttributionForSources(sources.filter((source) => source.value === value));
}

@Component({
  selector: 'app-source-attribution',
  template: `
    @if (sources().length || providerSources().length) {
      <div class="source-attribution">
        {{ label() }}
        @for (source of sources(); track source) {
          <a [href]="links[source].url" target="_blank" rel="noopener noreferrer">{{
            links[source].name
          }}</a>
        }
        @for (source of providerSources(); track source.key + source.url) {
          <a [href]="source.url" target="_blank" rel="noopener noreferrer">
            {{ source.label }} · {{ source.licence }}
          </a>
        }
      </div>
    }
  `,
  styles: [
    '.source-attribution { display: flex; flex-wrap: wrap; gap: 8px; font-size: 12px; color: var(--muted); }',
  ],
})
export class SourceAttribution {
  readonly sources = input.required<readonly DataSource[]>();
  readonly providerSources = input<readonly ProviderSource[]>([]);
  readonly label = input('Data sources:');
  readonly links = {
    foreverdb: { name: 'ForeverDB.net', url: 'https://foreverdb.net' },
    blizzard: { name: 'Blizzard', url: 'https://develop.battle.net/' },
    tk: { name: 'TK Auction House', url: 'https://auctionhouse.tk.gg/' },
  };
}
