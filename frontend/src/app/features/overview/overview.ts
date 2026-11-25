import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-overview-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">
        No character selected. General market browsing remains available.
      </section>
    } @else {
      <section class="panel">Character selected: {{ context.characterId() }}</section>
    }
    <section class="panel">
      <h2>Market intelligence</h2>
      <p>Synthetic fixture data is available in Market. Live refresh is not configured.</p>
    </section>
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
export class OverviewPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'overview')!;
  readonly context = inject(ApplicationContext);
}
