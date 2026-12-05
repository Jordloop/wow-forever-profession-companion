import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';
import { ApiService, CatalogItem } from './api.service';

describe('Catalog paging compatibility', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('uses server pages and slices legacy unpaged responses at the requested offset', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const items = Array.from({ length: 60 }, (_, id) => ({ id }) as CatalogItem);
    let result: CatalogItem[] = [];

    api.items('ore', 51, 50).subscribe((page) => (result = page));
    requests.expectOne('/api/v1/catalog/items?q=ore&limit=51&offset=50').flush(items);
    expect(result.map((item) => item.id)).toEqual(items.slice(50).map((item) => item.id));

    api.items('ore', 51, 50).subscribe((page) => (result = page));
    requests
      .expectOne('/api/v1/catalog/items?q=ore&limit=51&offset=50')
      .flush(items.slice(50), { headers: { 'X-Catalog-Paginated': 'true' } });
    expect(result.map((item) => item.id)).toEqual(items.slice(50).map((item) => item.id));
    requests.verify();
  });
});
