import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService, Character } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';
import { ApplicationContext } from '../../core/application-context';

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
          <div>
            <button (click)="select(character)">Select</button>
            <button (click)="remove(character)">Delete</button>
          </div>
        </div>
        <button (click)="open(character)">Open</button>
        @if (character.professions?.length) {
          @for (profession of character.professions!; track profession.profession) {
            <div class="line">
              <span>{{ profession.profession }} · skill {{ profession.skillLevel }}</span>
              <button (click)="removeProfession(character, profession.profession)">Remove</button>
            </div>
          }
        }
        @if (expandedId() === character.id) {
          <div class="editor">
            <label>Name <input [(ngModel)]="editName" /></label>
            <button (click)="rename(character)">Save name</button>
            <label
              >Mining skill <input type="number" [(ngModel)]="editMining" min="1" max="330"
            /></label>
            <button (click)="saveProfession(character, 'Mining')">Save Mining</button>
            <label
              >Herbalism skill <input type="number" [(ngModel)]="editHerbalism" min="1" max="330"
            /></label>
            <button (click)="saveProfession(character, 'Herbalism')">Save Herbalism</button>
          </div>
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
  private readonly context = inject(ApplicationContext);
  readonly characters = signal<Character[]>([]);
  readonly expandedId = signal<string | null>(null);
  name = '';
  mining = 1;
  herbalism = 1;
  editName = '';
  editMining = 1;
  editHerbalism = 1;

  constructor() {
    this.load();
  }

  load() {
    this.api.characters().subscribe({
      next: (value) => {
        this.characters.set(value);
        this.context.setCharacters(value);
      },
      error: () => {
        this.characters.set([]);
        this.context.setCharacters([]);
      },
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
    this.expandedId.set(character.id);
    this.api.character(character.id).subscribe((value) => {
      this.editName = value.name;
      this.editMining =
        value.professions?.find((profession) => profession.profession === 'Mining')?.skillLevel ??
        1;
      this.editHerbalism =
        value.professions?.find((profession) => profession.profession === 'Herbalism')
          ?.skillLevel ?? 1;
      this.characters.update((items) => items.map((item) => (item.id === value.id ? value : item)));
    });
  }

  select(character: Character) {
    this.context.selectCharacter(character.id);
  }

  rename(character: Character) {
    if (!this.editName.trim()) return;
    this.api.updateCharacter(character.id, this.editName).subscribe(() => this.load());
  }

  saveProfession(character: Character, profession: 'Mining' | 'Herbalism') {
    const skillLevel = profession === 'Mining' ? this.editMining : this.editHerbalism;
    this.api
      .setProfession(character.id, profession, skillLevel, 225)
      .subscribe(() => this.open(character));
  }

  removeProfession(character: Character, profession: string) {
    this.api.removeProfession(character.id, profession).subscribe(() => this.open(character));
  }

  remove(character: Character) {
    if (!confirm(`Delete ${character.name}?`)) return;
    this.api.deleteCharacter(character.id).subscribe(() => this.load());
  }
}
