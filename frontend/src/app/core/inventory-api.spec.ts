import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';
import { ApiService, InventoryTotal, InventoryTotalsPage } from './api.service';

describe('Inventory totals paging', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('uses the removal-capable endpoint only when a batch includes a removal', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const updates = [
      { itemId: 2770, remove: true as const },
      { itemId: 2840, quantity: 0 },
    ];
    api.setInventoryBulk('character-one', updates).subscribe();
    const removal = requests.expectOne('/api/v1/characters/character-one/inventory/changes');
    expect(removal.request.body).toEqual(updates);
    removal.flush({ updated: 2 });
    api.setInventoryBulk('character-one', [{ itemId: 2770, quantity: null }]).subscribe();
    requests.expectOne('/api/v1/characters/character-one/inventory').flush({ updated: 1 });
    requests.verify();
  });

  it('returns a bounded server page with the full aggregate count', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const copperOre: InventoryTotal = {
      itemId: 2770,
      name: 'Copper Ore',
      characterCount: 2,
      recordedTotal: 12,
      hasUnknown: false,
      knownCharacterCount: 2,
      totalCharacterCount: 2,
      holdings: [],
    };
    const result: InventoryTotalsPage[] = [];

    api.inventoryTotals(25, 25).subscribe((page) => result.push(page));
    requests.expectOne('/api/v1/inventory/totals?limit=25&offset=25').flush([copperOre], {
      headers: {
        'X-Inventory-Totals-Paginated': 'true',
        'X-Inventory-Totals-Count': '51',
      },
    });

    expect(result).toEqual([{ items: [copperOre], totalCount: 51 }]);
    requests.verify();
  });

  it('slices a legacy unpaged response at the requested offset', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const totals = Array.from({ length: 30 }, (_, itemId) => ({
      itemId,
      name: `Item ${itemId}`,
      characterCount: 1,
      recordedTotal: itemId,
      hasUnknown: false,
      knownCharacterCount: 1,
      totalCharacterCount: 1,
      holdings: [],
    }));
    const result: InventoryTotalsPage[] = [];

    api.inventoryTotals(25, 25).subscribe((page) => result.push(page));
    requests
      .expectOne('/api/v1/inventory/totals?limit=25&offset=25')
      .flush(totals as InventoryTotal[]);

    expect(result[0]?.items.map((item) => item.itemId)).toEqual([25, 26, 27, 28, 29]);
    expect(result[0]?.totalCount).toBe(30);
    requests.verify();
  });

  it('encodes the filter and requires explicit server support', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const result: InventoryTotalsPage[] = [];
    api.inventoryTotals(25, 0, '  Ore & Bar  ').subscribe((page) => result.push(page));
    requests
      .expectOne('/api/v1/inventory/totals?limit=25&offset=0&search=Ore%20%26%20Bar')
      .flush([], {
        headers: {
          'X-Inventory-Totals-Paginated': 'true',
          'X-Inventory-Totals-Filtered': 'true',
          'X-Inventory-Totals-Count': '0',
        },
      });
    expect(result).toEqual([{ items: [], totalCount: 0 }]);

    let failure: Error | undefined;
    api.inventoryTotals(25, 0, 'ore').subscribe({ error: (error: Error) => (failure = error) });
    requests.expectOne('/api/v1/inventory/totals?limit=25&offset=0&search=ore').flush([], {
      headers: { 'X-Inventory-Totals-Paginated': 'true', 'X-Inventory-Totals-Count': '0' },
    });
    expect(failure?.message).toContain('does not support filtering');
    requests.verify();
  });
});
