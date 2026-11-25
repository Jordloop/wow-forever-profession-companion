import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService, Character } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-characters-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p class="muted">{{ workspace.description }}</p>
    <section class="panel">
      <h2>Create character</h2>
      <label>Name <input [(ngModel)]="name" /></label>
      <div class="line">
        <label>Mining skill <input type="number" [(ngModel)]="mining" min="1" max="330" /></label>
        <label
          >Herbalism skill <input type="number" [(ngModel)]="herbalism" min="1" max="330"
        /></label>
      </div>
      <button (click)="create()">Create</button>
    </section>
    @for (character of characters(); track character.id) {
      <section class="panel">
        <div class="line">
          <h2>{{ character.name }}</h2>
          <button (click)="remove(character)">Delete</button>
        </div>
        <button (click)="open(character)">Open</button>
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
      .line {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 12px;
      }
      .line h2 {
        margin: 0;
      }
      .muted {
        color: var(--muted);
      }
      label {
        display: block;
        margin: 8px 0;
      }
    `,
  ],
})
export class CharactersPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'characters')!;
  private readonly api = inject(ApiService);
  readonly characters = signal<Character[]>([]);
  name = '';
  mining = 1;
  herbalism = 1;

  constructor() {
    this.load();
  }

  load() {
    this.api.characters().subscribe({
      next: (value) => this.characters.set(value),
      error: () => this.characters.set([]),
    });
  }

  create() {
    if (!this.name.trim()) return;
    this.api
      .createCharacter(this.name.trim(), [
        { profession: 'Mining', skillLevel: this.mining, rankCap: 225 },
        { profession: 'Herbalism', skillLevel: this.herbalism, rankCap: 225 },
      ])
      .subscribe(() => {
        this.name = '';
        this.load();
      });
  }

  open(character: Character) {
    this.api
      .character(character.id)
      .subscribe((value) =>
        this.characters.update((items) =>
          items.map((item) => (item.id === value.id ? value : item)),
        ),
      );
  }

  remove(character: Character) {
    if (!confirm(`Delete ${character.name}?`)) return;
    this.api.deleteCharacter(character.id).subscribe(() => this.load());
  }
}
