import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ApplicationContext } from './core/application-context';
import { workspaces } from './core/workspaces';
import { ErrorNoticeComponent } from './shared/error-notice';
import { ApiService, Character } from './core/api.service';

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
  readonly characters = signal<Character[]>([]);
  readonly refreshMessage = signal('No market snapshot available');
  selectedCharacterId: string | null = null;

  constructor() {
    this.api.characters().subscribe({
      next: (value) => this.characters.set(value),
      error: () => this.characters.set([]),
    });
  }

  selectCharacter(id: string | null) {
    this.context.selectCharacter(id);
  }

  refresh() {
    this.api.runSync('current-market').subscribe((result) => {
      this.refreshMessage.set(result.message);
    });
  }
}
