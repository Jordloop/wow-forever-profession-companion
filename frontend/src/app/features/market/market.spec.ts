import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService, CatalogItem, MarketItem, MarketListing } from '../../core/api.service';
import { MarketPage } from './market';

const catalogItem: CatalogItem = {
  id: 2770,
  name: 'Copper Ore',
  vendorSellCopper: null,
  retrievedAt: null,
  verificationStatus: 'VERIFIED',
};

const listing: MarketListing = {
  providerListingId: 'listing-1',
  unitPriceCopper: 125,
  availableQuantity: null,
  timeLeft: null,
  provider: 'foreverdb',
  provenance: 'foreverdb',
  observedAt: '2026-01-01T10:00:00Z',
  retrievedAt: '2026-01-01T10:01:00Z',
  publishedAt: '2026-01-01T10:02:00Z',
};

describe('MarketPage current publication detail', () => {
  let fixture: ComponentFixture<MarketPage>;
  let api: {
    items: ReturnType<typeof vi.fn>;
    market: ReturnType<typeof vi.fn>;
    marketListings: ReturnType<typeof vi.fn>;
    history: ReturnType<typeof vi.fn>;
    watchlist: ReturnType<typeof vi.fn>;
  };

  beforeEach(async () => {
    api = {
      items: vi.fn(() => of([catalogItem])),
      market: vi.fn(),
      marketListings: vi.fn(),
      history: vi.fn(() => of([])),
      watchlist: vi.fn(() => of([])),
    };
    await TestBed.configureTestingModule({
      imports: [MarketPage],
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
  });

  it('shows individual listings without treating unknown quantity as zero', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          supply: null,
          supplyComplete: false,
          listingCount: 2,
          listingRecordsSupported: true,
          provenance: 'foreverdb',
        }),
      ),
    );
    api.marketListings.mockReturnValue(of([listing]));
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    fixture.componentInstance.select(catalogItem);
    await fixture.whenStable();
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Available supply: Unknown');
    expect(text).toContain('Auction listing records: 2');
    expect(text).toContain('0g 1s 25c per unit');
    expect(text).toContain('Quantity unavailable');
    const sourceLink = fixture.nativeElement.querySelector(
      'app-source-attribution a',
    ) as HTMLAnchorElement;
    expect(sourceLink.href).toBe('https://foreverdb.net/');
  });

  it('shows a verified complete empty snapshot as zero supply and zero listing records', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          supply: 0,
          supplyComplete: true,
          listingCount: 0,
          listingRecordsSupported: true,
          provenance: 'blizzard',
        }),
      ),
    );
    api.marketListings.mockReturnValue(of([]));
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    fixture.componentInstance.select(catalogItem);
    await fixture.whenStable();
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Available supply: 0');
    expect(text).toContain('Auction listing records: 0');
    expect(text).toContain('The published snapshot contains no current listings.');
  });

  it('does not request individual listings when the publication says unsupported', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          listingRecordsSupported: false,
          provenance: 'blizzard',
        }),
      ),
    );
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    fixture.componentInstance.select(catalogItem);
    await fixture.whenStable();

    expect(api.marketListings).not.toHaveBeenCalled();
  });
});

function marketItem(overrides: Partial<MarketItem>): MarketItem {
  return {
    ...catalogItem,
    minimumCopper: 100,
    medianCopper: 150,
    quantityWeightedMedianCopper: 125,
    supply: 2,
    supplyComplete: true,
    listingCount: 2,
    maximumCopper: null,
    maximumVerified: false,
    medianMethod: 'LISTING_RECORD_FLOOR_AND_QUANTITY_WEIGHTED_LOWER_MEDIAN',
    listingRecordsSupported: true,
    observedAt: '2026-01-01T10:00:00Z',
    retrievedAt: '2026-01-01T10:01:00Z',
    publishedAt: '2026-01-01T10:02:00Z',
    provenance: 'source',
    region: 'US',
    ruleset: 'Normal',
    faction: 'Alliance',
    ...overrides,
  };
}
