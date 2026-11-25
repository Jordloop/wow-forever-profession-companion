import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApiService } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-settings-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <section class="panel">
      <h2>Synchronization</h2>
      @for (workflow of workflows(); track workflow.workflow) {
        <div class="row">
          <div>
            <strong>{{ workflow.workflow }}</strong
            ><br /><small>{{ workflow.status }} · fixture={{ workflow.fixtureBacked }}</small>
          </div>
          <button (click)="run(workflow.workflow)">Run fixture sync</button>
        </div>
      }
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
      .row {
        display: flex;
        justify-content: space-between;
        align-items: center;
        border-bottom: 1px solid var(--border);
        padding: 8px 0;
      }
    `,
  ],
})
export class SettingsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'settings')!;
  private readonly api = inject(ApiService);
  readonly workflows = signal<Array<{ workflow: string; status: string; fixtureBacked: boolean }>>(
    [],
  );

  constructor() {
    this.load();
  }

  load() {
    this.api.syncStatus().subscribe({
      next: (value) => this.workflows.set(value),
      error: () => this.workflows.set([]),
    });
  }

  run(workflow: string) {
    this.api.runSync(workflow).subscribe(() => this.load());
  }
}
