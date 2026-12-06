import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { afterEach, describe, it, expect, vi } from 'vitest';
import { App } from './app';
import { routes } from './app.routes';
import { workspaces } from './core/workspaces';
import { ApplicationContext } from './core/application-context';
import { ApiService, type Character, SyncExecution, SyncWorkflowStatus } from './core/api.service';
import { SynchronizationCoordinator } from './core/synchronization-coordinator';
import { SourceAttribution } from './shared/source-attribution';
import { of, Subject, throwError } from 'rxjs';

const currentMarketStatus: SyncWorkflowStatus = {
  workflow: 'current-market',
  datasetKey: 'US|Normal|Alliance',
  provider: 'test-provider',
  availability: 'READY',
  status: 'NOT_RUN',
  phase: null,
  progressCurrent: null,
  progressTotal: null,
  activeExecutionId: null,
  lastAttemptAt: null,
  lastSuccessAt: null,
  observedAt: null,
  retrievedAt: null,
  publishedAt: null,
  nextEligibleAt: null,
  contentFingerprint: null,
  cached: false,
  coverage: null,
  failureReason: null,
};

const queuedMarketRun: SyncExecution = {
  id: 'market-run',
  workflow: 'current-market',
  datasetKey: 'US|Normal|Alliance',
  triggerType: 'MANUAL',
  provider: 'test-provider',
  correlationId: 'market-correlation',
  status: 'QUEUED',
  phase: 'QUEUED',
  progressCurrent: null,
  progressTotal: null,
  queuedAt: '2026-11-25T10:00:00Z',
  startedAt: null,
  completedAt: null,
  nextAttemptAt: null,
  sourceObservedAt: null,
  retrievedAt: null,
  publishedAt: null,
  cached: false,
  failureCode: null,
  failureReason: null,
  coverage: null,
};

function apiStub() {
  let queued = false;
  return {
    characters: () => of([] as Character[]),
    syncStatus: () =>
      of([
        queued
          ? {
              ...currentMarketStatus,
              status: 'QUEUED',
              activeExecutionId: queuedMarketRun.id,
            }
          : currentMarketStatus,
      ]),
    syncExecutions: () => of(queued ? [queuedMarketRun] : []),
    syncAttempts: () => of([]),
    triggerSync: vi.fn(() => {
      queued = true;
      return of(queuedMarketRun);
    }),
    syncExecution: () => of(queuedMarketRun),
  };
}

describe('Frontend foundation', () => {
  afterEach(() => localStorage.clear());

  it('shows retained market data when synchronization is unavailable', async () => {
    const api = apiStub();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const fixture = TestBed.createComponent(App);
    TestBed.inject(SynchronizationCoordinator).workflows.set([
      {
        ...currentMarketStatus,
        provider: 'TK',
        availability: 'UNAVAILABLE',
        status: 'SUCCEEDED',
        lastSuccessAt: '2026-11-25T10:00:00Z',
        observedAt: '2026-11-25T09:55:00Z',
        publishedAt: '2026-11-25T10:00:00Z',
      },
    ]);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Cached market data is available');
    expect(fixture.nativeElement.textContent).toContain('synchronization is unavailable');
    expect(fixture.nativeElement.textContent).not.toContain(
      'No current-market provider is configured.',
    );
    expect(
      (fixture.nativeElement.querySelector('header button') as HTMLButtonElement).disabled,
    ).toBe(true);
  });

  it('renders the shell and all workspace links', async () => {
    const api = apiStub();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const fixture = TestBed.createComponent(App);
    TestBed.inject(SynchronizationCoordinator).workflows.set([currentMarketStatus]);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Profession Companion');
    expect(fixture.nativeElement.querySelectorAll('nav a').length).toBe(workspaces.length);
    expect(fixture.nativeElement.textContent).toContain('Catalog and profession data provided by');
    expect(
      fixture.nativeElement.querySelector('footer a[href="https://foreverdb.net"]'),
    ).not.toBeNull();
    expect(
      fixture.nativeElement.querySelector('footer a[href="https://auctionhouse.tk.gg/"]'),
    ).not.toBeNull();
    const refresh = fixture.nativeElement.querySelector('header button') as HTMLButtonElement;
    refresh.click();
    expect(api.triggerSync).toHaveBeenCalledWith('current-market', {
      region: 'US',
      ruleset: 'Normal',
      faction: 'Alliance',
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      'Current-market synchronization is in progress',
    );
  });

  it('selects the persisted default character after the startup character list loads', async () => {
    localStorage.setItem('profession-companion.default-character-id', 'startup-character');
    const api = apiStub();
    api.characters = () => of([{ id: 'startup-character', name: 'Default Character' }]);
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(TestBed.inject(ApplicationContext).characterId()).toBe('startup-character');
    expect(
      fixture.nativeElement.querySelector('header select').selectedOptions[0].textContent,
    ).toBe('Default Character');
    localStorage.removeItem('profession-companion.default-character-id');
  });

  it('does not show a different market execution after the market context changes', async () => {
    const api = apiStub();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const fixture = TestBed.createComponent(App);
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    coordinator.workflows.set([
      {
        ...currentMarketStatus,
        status: 'RUNNING',
        activeExecutionId: queuedMarketRun.id,
      },
    ]);
    coordinator.executions.set([{ ...queuedMarketRun, status: 'RUNNING', phase: 'FETCHING' }]);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('synchronization is in progress');

    TestBed.inject(ApplicationContext).setMarket({
      region: 'EU',
      ruleset: 'Normal',
      faction: 'Alliance',
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('synchronization running');
    expect(fixture.nativeElement.textContent).not.toContain('US|Normal|Alliance');
    expect(fixture.nativeElement.textContent).toContain(
      'Market status is unavailable; cached data availability is unknown.',
    );
  });

  it('navigates to every workspace', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter(routes)] });
    const harness = await RouterTestingHarness.create();
    for (const workspace of workspaces) {
      await harness.navigateByUrl('/' + workspace.path);
      expect(harness.routeNativeElement?.querySelector('h1')?.textContent).toBe(workspace.title);
    }
  });

  it('uses Opportunities as the landing route and defers Overview', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter(routes)] });
    const harness = await RouterTestingHarness.create();
    for (const path of ['/', '/overview', '/not-a-workspace']) {
      await harness.navigateByUrl(path);
      expect(harness.routeNativeElement?.querySelector('h1')?.textContent).toBe('Opportunities');
    }
  });

  it('keeps market context independent of character selection', () => {
    const context = new ApplicationContext();
    expect(context.characterId()).toBeNull();
    context.selectCharacter('test-character');
    expect(context.characterId()).toBe('test-character');
    expect(context.market()).toEqual({ region: 'US', ruleset: 'Normal', faction: 'Alliance' });
    context.selectCharacter(null);
    expect(context.characterId()).toBeNull();
  });

  it('ignores a stale startup character list response', async () => {
    const api = apiStub();
    const pending = new Subject<never[]>();
    vi.spyOn(api, 'characters').mockReturnValueOnce(pending);
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const context = TestBed.inject(ApplicationContext);
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();

    const request = context.beginCharacterListRequest();
    context.setCharacters([{ id: 'current', name: 'Current Character' }], request);
    pending.next([]);
    fixture.detectChanges();

    expect(context.characters()).toEqual([{ id: 'current', name: 'Current Character' }]);
  });

  it('reports a startup character-list failure without clearing existing state', async () => {
    const api = apiStub();
    vi.spyOn(api, 'characters')
      .mockReturnValueOnce(throwError(() => new Error('unavailable')))
      .mockReturnValueOnce(of([{ id: 'recovered', name: 'Recovered Character' }]));
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes), { provide: ApiService, useValue: api }],
    }).compileComponents();
    const context = TestBed.inject(ApplicationContext);
    const request = context.beginCharacterListRequest();
    context.setCharacters([{ id: 'current', name: 'Current Character' }], request);
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();

    expect(context.characters()).toEqual([{ id: 'current', name: 'Current Character' }]);
    expect(fixture.nativeElement.textContent).toContain(
      'Characters could not be loaded. Try again.',
    );
    const retry = fixture.nativeElement.querySelector(
      'button[aria-label="Retry character list"]',
    ) as HTMLButtonElement;
    retry.click();
    fixture.detectChanges();

    expect(context.characters()).toEqual([{ id: 'recovered', name: 'Recovered Character' }]);
    expect(context.characterListError()).toBeNull();
  });

  it('shows a visible ForeverDB link when that source is used', () => {
    const fixture = TestBed.createComponent(SourceAttribution);
    fixture.componentRef.setInput('sources', ['foreverdb']);
    fixture.detectChanges();
    const link = fixture.nativeElement.querySelector('a');
    expect(link.textContent).toBe('ForeverDB.net');
    expect(link.getAttribute('href')).toBe('https://foreverdb.net');
    fixture.componentRef.setInput('sources', []);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('a')).toBeNull();
  });
});
