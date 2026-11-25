import { Component, HostListener, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ApplicationContext } from './core/application-context';
import { workspaces } from './core/workspaces';
import { ErrorNoticeComponent } from './shared/error-notice';
import { ApiService } from './core/api.service';

@Component({
  selector: 'app-root',
  imports: [FormsModule, RouterLink, RouterLinkActive, RouterOutlet, ErrorNoticeComponent],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  readonly context = inject(ApplicationContext);
  readonly groups = ['Gameplay', 'Management'] as const;
  readonly workspaces = workspaces;
  private readonly api = inject(ApiService);
  readonly refreshMessage = signal('No market snapshot available');

  constructor() {
    this.api.characters().subscribe({
      next: (value) => this.context.setCharacters(value),
      error: () => this.context.setCharacters([]),
    });
  }

  selectCharacter(id: string | null) {
    this.context.selectCharacter(id);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    if (!this.context.hasUnsavedEdits()) return;
    event.preventDefault();
    event.returnValue = '';
  }
}
