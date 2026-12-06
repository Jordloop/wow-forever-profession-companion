import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';
import { ApiService } from './api.service';

describe('Profitability API', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('passes calculation inputs and omits the character for general estimates', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const http = TestBed.inject(HttpTestingController);
    api.profitability('FDB 1', 3, 'QUANTITY_WEIGHTED_MEDIAN', null, 'disabled').subscribe();
    const request = http.expectOne((req) => req.url === '/api/v1/profitability/recipes/FDB%201');
    expect(request.request.params.get('batches')).toBe('3');
    expect(request.request.params.get('scenario')).toBe('QUANTITY_WEIGHTED_MEDIAN');
    expect(request.request.params.get('inventoryFreshnessInterval')).toBe('disabled');
    expect(request.request.params.has('characterId')).toBe(false);
    request.flush({});
    api.profitability('FDB-1', 1, 'LOWEST_ASK', 'character-one', '7').subscribe();
    const personal = http.expectOne((req) => req.url === '/api/v1/profitability/recipes/FDB-1');
    expect(personal.request.params.get('characterId')).toBe('character-one');
    personal.flush({});
    http.verify();
  });

  it('passes acquisition context without dropping pricing or character inputs', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ApiService],
    });
    const api = TestBed.inject(ApiService);
    const http = TestBed.inject(HttpTestingController);
    api
      .acquisition('FDB 1', 3, 'QUANTITY_WEIGHTED_MEDIAN', 'character-one', 'disabled')
      .subscribe();
    const request = http.expectOne(
      (req) => req.url === '/api/v1/profitability/recipes/FDB%201/acquisition',
    );
    expect(request.request.params.get('batches')).toBe('3');
    expect(request.request.params.get('scenario')).toBe('QUANTITY_WEIGHTED_MEDIAN');
    expect(request.request.params.get('characterId')).toBe('character-one');
    expect(request.request.params.get('inventoryFreshnessInterval')).toBe('disabled');
    request.flush({});
    http.verify();
  });
});
