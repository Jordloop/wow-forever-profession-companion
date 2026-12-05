import {
  HttpClient,
  HttpErrorResponse,
  provideHttpClient,
  withInterceptors,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApplicationErrorHandler, apiErrorInterceptor, ErrorNoticeService } from './error-handling';
import { ErrorNoticeComponent } from '../shared/error-notice';
import { ApiService } from './api.service';

describe('Application error handling', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.restoreAllMocks();
  });

  it('shows a safe message and the server correlation ID for HTTP failures', () => {
    TestBed.configureTestingModule({
      imports: [ErrorNoticeComponent],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    const client = TestBed.inject(HttpClient);
    const requests = TestBed.inject(HttpTestingController);
    const notices = TestBed.inject(ErrorNoticeService);
    let receivedError: unknown;

    client.get('/api/example').subscribe({ error: (error) => (receivedError = error) });
    requests.expectOne('/api/example').flush(
      { detail: 'private server detail', correlationId: '01234567-89ab-cdef-0123-456789abcdef' },
      {
        status: 500,
        statusText: 'Internal Server Error',
        headers: { 'X-Correlation-ID': '01234567-89ab-cdef-0123-456789abcdef' },
      },
    );

    expect(receivedError).toBeInstanceOf(HttpErrorResponse);
    expect(notices.notice()).toEqual({
      message:
        'A server error occurred. Try again. Provide this diagnostic ID if the problem continues.',
      diagnosticId: '01234567-89ab-cdef-0123-456789abcdef',
    });

    const fixture = TestBed.createComponent(ErrorNoticeComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain(
      '01234567-89ab-cdef-0123-456789abcdef',
    );
    fixture.nativeElement.querySelector('button').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]')).toBeNull();
    requests.verify();
  });

  it('generates a diagnostic ID for connection failures', () => {
    const notices = new ErrorNoticeService();
    notices.reportHttpFailure(new HttpErrorResponse({ status: 0 }));

    expect(notices.notice()?.message).toContain('server could not be reached');
    expect(notices.notice()?.diagnosticId).toMatch(
      /^client-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
    );
    expect(notices.notice()?.diagnosticId).not.toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
    );
  });

  it('suppresses only expected missing market snapshots while preserving other HTTP alerts', () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    const api = TestBed.inject(ApiService);
    const requests = TestBed.inject(HttpTestingController);
    const notices = TestBed.inject(ErrorNoticeService);
    api.market(123).subscribe({ error: () => undefined });
    requests.expectOne('/api/v1/markets/123').flush(
      { title: 'MARKET_UNAVAILABLE' }, { status: 404, statusText: 'Not Found' },
    );
    expect(notices.notice()).toBeNull();

    api.market(124).subscribe({ error: () => undefined });
    requests.expectOne('/api/v1/markets/124').flush(
      { title: 'OTHER_ERROR' }, { status: 404, statusText: 'Not Found' },
    );
    expect(notices.notice()?.message).toContain('not found');
    notices.dismiss();

    api.market(125).subscribe({ error: () => undefined });
    requests.expectOne('/api/v1/markets/125').flush(
      { title: 'MARKET_UNAVAILABLE' }, { status: 500, statusText: 'Server Error' },
    );
    expect(notices.notice()?.message).toContain('server error');
    requests.verify();
  });

  it('does not log or display uncaught exception details', () => {
    TestBed.configureTestingModule({ providers: [ApplicationErrorHandler] });
    const notices = TestBed.inject(ErrorNoticeService);
    const handler = TestBed.inject(ApplicationErrorHandler);
    const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);

    handler.handleError(new Error('private client detail'));

    expect(log).toHaveBeenCalledTimes(1);
    expect(log.mock.calls[0].join(' ')).not.toContain('private client detail');
    expect(notices.notice()?.message).toContain('unexpected application error');
    expect(notices.notice()?.diagnosticId).toMatch(
      /^client-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
    );
  });
});
