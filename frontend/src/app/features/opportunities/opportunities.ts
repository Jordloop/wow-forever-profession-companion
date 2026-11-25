import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-opportunities-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">
        Select a character for inventory-aware opportunities. A general buy-all estimate is not yet
        enabled.
      </section>
    } @else {
      <section class="panel">
        <h2>Processing</h2>
        <p>
          Smelt Bronze: synthetic fixture, 5% sale commission example. No live price or inventory
          calculation is represented as final.
        </p>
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
export class OpportunitiesPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'opportunities')!;
  readonly context = inject(ApplicationContext);
}
