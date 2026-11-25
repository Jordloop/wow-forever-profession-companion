import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApiService } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-reference-data-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (corrections().length === 0) {
      <section class="panel"><p>No manual reference corrections.</p></section>
    }
    @for (correction of corrections(); track correction.subjectKey + correction.fieldName) {
      <section class="panel">
        <strong>{{ correction.subjectType }} · {{ correction.subjectKey }}</strong>
        <p>{{ correction.fieldName }}: {{ correction.correctedValue ?? 'Unknown' }}</p>
        <small>{{ correction.precedence }} · {{ correction.verificationStatus }}</small>
        @if (correction.evidenceNote) {
          <p>{{ correction.evidenceNote }}</p>
        }
      </section>
    }
  `,
  styles: [
    `
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 12px;
        margin: 10px 0;
      }
    `,
  ],
})
export class ReferenceDataPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'reference-data')!;
  private readonly api = inject(ApiService);
  readonly corrections = signal<
    Array<{
      subjectType: string;
      subjectKey: string;
      fieldName: string;
      correctedValue: string | null;
      evidenceNote: string | null;
      precedence: string;
      verificationStatus: string;
    }>
  >([]);

  constructor() {
    this.api.corrections().subscribe({
      next: (value) => this.corrections.set(value),
      error: () => this.corrections.set([]),
    });
  }
}
