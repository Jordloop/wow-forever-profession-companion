import { CommonModule } from '@angular/common';
import { Component, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiService, type Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { formatMissing } from '../../shared/formatting';

type ProfessionName = 'Mining' | 'Herbalism';

@Component({
  selector: 'app-characters-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p class="muted">{{ workspace.description }}</p>
    @if (error()) {
      <section class="panel error" role="alert">{{ error() }}</section>
    }
    @if (notice()) {
      <section class="panel notice" role="status">{{ notice() }}</section>
    }
    @if (context.defaultCharacterError()) {
      <section class="panel error" role="alert">{{ context.defaultCharacterError() }}</section>
    }
    @if (!loaded() && loading()) {
      <section class="panel" role="status">Loading characters…</section>
    }
    @if (listError()) {
      <section class="panel error" role="alert">
        {{ listError() }}
        <button
          type="button"
          aria-label="Retry character list"
          (click)="load()"
          [disabled]="loading()"
        >
          Retry
        </button>
      </section>
    }
    @if (loading() && loaded()) {
      <section class="panel" role="status">Refreshing characters…</section>
    }
    @if (loaded() && !loading() && characters().length === 0 && !listError()) {
      <section class="panel" role="status">No characters yet.</section>
    }
    <section class="panel">
      @if (characters().length) {
        <div class="table-scroll">
          <table>
            <thead>
              <tr>
                <th scope="col">Name</th>
                <th scope="col">Mining</th>
                <th scope="col">Herbalism</th>
                <th scope="col">Default</th>
                <th scope="col">Actions</th>
              </tr>
            </thead>
            <tbody>
              @for (character of characters(); track character.id) {
                <tr>
                  <th scope="row">{{ character.name }}</th>
                  <td>{{ skillFor(character, 'Mining') }}</td>
                  <td>{{ skillFor(character, 'Herbalism') }}</td>
                  <td>
                    <button
                      type="button"
                      [attr.aria-label]="
                        context.defaultCharacterId() === character.id
                          ? 'Clear default character'
                          : 'Set ' + character.name + ' as default'
                      "
                      [attr.aria-pressed]="context.defaultCharacterId() === character.id"
                      (click)="setDefault(character)"
                    >
                      {{
                        context.defaultCharacterId() === character.id
                          ? '★ Default'
                          : '☆ Set default'
                      }}
                    </button>
                  </td>
                  <td>
                    <button
                      (click)="select(character)"
                      [attr.aria-label]="'Select ' + character.name"
                    >
                      Select
                    </button>
                    <button (click)="open(character)" [attr.aria-label]="'Open ' + character.name">
                      Open
                    </button>
                    <button
                      (click)="remove(character)"
                      [attr.aria-label]="'Delete ' + character.name"
                    >
                      Delete
                    </button>
                    @if (characterErrors()[character.id]) {
                      <span class="error" role="alert">{{ characterErrors()[character.id] }}</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
      <button (click)="creatingForm.set(!creatingForm())" [attr.aria-expanded]="creatingForm()">
        {{ creatingForm() ? 'Close creation' : 'Create character' }}
      </button>
    </section>
    @if (creatingForm()) {
      <section class="panel">
        <h2>Create character</h2>
        <label>Name <input [(ngModel)]="name" name="newCharacterName" /></label>
        <fieldset>
          <legend>Professions (select at least one)</legend>
          <label class="choice">
            <input type="checkbox" [(ngModel)]="includeMining" name="includeMining" />
            Include Mining
          </label>
          @if (includeMining) {
            <label
              >Mining skill
              <input type="number" [(ngModel)]="mining" name="newMiningSkill" min="1" max="330" />
            </label>
          }
          <label class="choice">
            <input type="checkbox" [(ngModel)]="includeHerbalism" name="includeHerbalism" />
            Include Herbalism
          </label>
          @if (includeHerbalism) {
            <label
              >Herbalism skill
              <input
                type="number"
                [(ngModel)]="herbalism"
                name="newHerbalismSkill"
                min="1"
                max="330"
              />
            </label>
          }
        </fieldset>
        <button (click)="create()" [disabled]="creating()">
          {{ creating() ? 'Creating…' : 'Create' }}
        </button>
      </section>
    }
    @for (character of characters(); track character.id) {
      @if (expandedId() === character.id) {
        <section class="panel">
          <div class="line">
            <h2>{{ character.name }}</h2>
            <button (click)="closeDetails()">Close details</button>
          </div>
          <button (click)="open(character)">
            {{ expandedId() === character.id ? 'Reload details' : 'Open' }}
          </button>
          @if (characterNotices()[character.id]) {
            <p role="status">{{ characterNotices()[character.id] }}</p>
          }
          @if (expandedId() === character.id) {
            @if (
              loadingCharacterId() === character.id &&
              detailLoadedId() !== character.id &&
              !characterNotices()[character.id]
            ) {
              <p role="status">Loading {{ character.name }}…</p>
            }
            @if (detailLoadedId() === character.id && character.professions) {
              <div class="editor">
                <h3>Character details</h3>
                <label
                  >Name <input [(ngModel)]="editName" [name]="'editName' + character.id"
                /></label>
                <button (click)="rename(character)">Save name</button>
                @if (character.professions.length === 0) {
                  <p>No professions are recorded for this character.</p>
                }
                @for (profession of character.professions; track profession.profession) {
                  <div class="line">
                    <span>
                      {{ profession.profession }} · skill {{ profession.skillLevel }} · rank cap
                      {{ formatMissing(profession.rankCap) }}
                    </span>
                    <button (click)="removeProfession(character, profession.profession)">
                      Remove {{ profession.profession }}
                    </button>
                  </div>
                  <div class="goal-editor">
                    <h4>{{ profession.profession }} goal</h4>
                    <label>
                      Target skill
                      <input
                        type="number"
                        [(ngModel)]="goalTargets[goalKey(character.id, profession.profession)]"
                        [name]="'goalTarget' + character.id + profession.profession"
                        min="1"
                        max="330"
                      />
                    </label>
                    <label>
                      Strategy
                      <select
                        [(ngModel)]="goalStrategies[goalKey(character.id, profession.profession)]"
                        [name]="'goalStrategy' + character.id + profession.profession"
                      >
                        <option value="Speed">Speed</option>
                        <option value="Economy">Economy</option>
                        <option value="Balanced">Balanced</option>
                      </select>
                    </label>
                    <button (click)="saveGoal(character, profession.profession)">
                      Save {{ profession.profession }} goal
                    </button>
                  </div>
                }
                <h3>Profession skills</h3>
                <label
                  >Mining skill
                  <input
                    type="number"
                    [(ngModel)]="editMining"
                    [name]="'editMining' + character.id"
                    min="1"
                    max="330"
                  />
                </label>
                <button (click)="saveProfession(character, 'Mining')">
                  {{ hasProfession(character, 'Mining') ? 'Save Mining' : 'Add Mining' }}
                </button>
                <label
                  >Herbalism skill
                  <input
                    type="number"
                    [(ngModel)]="editHerbalism"
                    [name]="'editHerbalism' + character.id"
                    min="1"
                    max="330"
                  />
                </label>
                <button (click)="saveProfession(character, 'Herbalism')">
                  {{ hasProfession(character, 'Herbalism') ? 'Save Herbalism' : 'Add Herbalism' }}
                </button>
              </div>
            }
          }
        </section>
      }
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
      .choice {
        display: flex;
        align-items: center;
        gap: 8px;
      }
      fieldset {
        border: 1px solid var(--border);
        margin: 12px 0;
      }
      .editor {
        border-top: 1px solid var(--border);
        margin-top: 12px;
        padding-top: 8px;
      }
      .goal-editor {
        border-top: 1px solid var(--border);
        margin: 8px 0;
        padding-top: 8px;
      }
      .table-scroll {
        overflow-x: auto;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        text-align: left;
      }
      th,
      td {
        padding: 8px;
        border-bottom: 1px solid var(--border);
      }
      td button {
        margin-right: 4px;
      }
      .error {
        color: var(--danger, #f88);
      }
      button[aria-pressed='true'] {
        border-color: var(--accent);
        color: var(--accent);
      }
    `,
  ],
})
export class CharactersPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'characters')!;
  private readonly api = inject(ApiService);
  readonly context = inject(ApplicationContext);
  readonly characters = signal<Character[]>([]);
  readonly expandedId = signal<string | null>(null);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly listError = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly characterErrors = signal<Record<string, string>>({});
  readonly characterNotices = signal<Record<string, string>>({});
  readonly loadingCharacterId = signal<string | null>(null);
  readonly detailLoadedId = signal<string | null>(null);
  readonly creating = signal(false);
  readonly creatingForm = signal(false);
  name = '';
  includeMining = false;
  includeHerbalism = false;
  mining = 1;
  herbalism = 1;
  editName = '';
  editMining = 1;
  editHerbalism = 1;
  goalTargets: Record<string, number> = {};
  goalStrategies: Record<string, string> = {};
  private listRequest = 0;
  private detailRequest = 0;

  constructor() {
    let previousSelection = this.context.characterId();
    effect(() => {
      const selectedCharacter = this.context.characterId();
      const expandedCharacter = this.expandedId();
      if (selectedCharacter === previousSelection) return;
      previousSelection = selectedCharacter;
      if (expandedCharacter && selectedCharacter !== expandedCharacter) {
        this.expandedId.set(null);
        this.loadingCharacterId.set(null);
        this.detailLoadedId.set(null);
        this.detailRequest += 1;
      }
    });
    this.load();
  }

  readonly formatMissing = formatMissing;

  load(): void {
    const request = ++this.listRequest;
    const contextRequest = this.context.beginCharacterListRequest();
    this.loading.set(true);
    this.listError.set(null);
    this.api.characters().subscribe({
      next: (value) => {
        if (request !== this.listRequest) return;
        if (this.context.setCharacters(value, contextRequest)) {
          this.characters.set(value);
          this.loaded.set(true);
        }
        this.loading.set(false);
      },
      error: () => {
        if (request !== this.listRequest) return;
        if (this.context.failCharacterListRequest(contextRequest)) {
          this.listError.set('Characters could not be loaded. Try again.');
        }
        this.loading.set(false);
      },
    });
  }

  create(): void {
    this.error.set(null);
    this.notice.set(null);
    if (!this.name.trim()) {
      this.error.set('Enter a character name.');
      return;
    }
    const professions: Array<{
      profession: ProfessionName;
      skillLevel: number;
      rankCap: null;
    }> = [];
    if (this.includeMining) {
      if (!this.validSkill(this.mining)) {
        this.error.set('Enter a Mining skill from 1 to 330.');
        return;
      }
      professions.push({ profession: 'Mining', skillLevel: this.mining, rankCap: null });
    }
    if (this.includeHerbalism) {
      if (!this.validSkill(this.herbalism)) {
        this.error.set('Enter a Herbalism skill from 1 to 330.');
        return;
      }
      professions.push({ profession: 'Herbalism', skillLevel: this.herbalism, rankCap: null });
    }
    if (professions.length === 0) {
      this.error.set('Select at least one profession.');
      return;
    }

    this.creating.set(true);
    this.api.createCharacter(this.name.trim(), professions).subscribe({
      next: () => {
        this.creating.set(false);
        this.creatingForm.set(false);
        this.name = '';
        this.includeMining = false;
        this.includeHerbalism = false;
        this.notice.set('Character created.');
        this.load();
      },
      error: () => {
        this.creating.set(false);
        this.error.set('The character could not be created. Check the details and try again.');
      },
    });
  }

  open(character: Character): void {
    const request = ++this.detailRequest;
    const selectedCharacter = this.context.characterId();
    this.expandedId.set(character.id);
    this.loadingCharacterId.set(character.id);
    this.detailLoadedId.set(null);
    this.setCharacterMessage(character.id, null);
    this.api.character(character.id).subscribe({
      next: (value) => {
        if (
          request !== this.detailRequest ||
          this.expandedId() !== character.id ||
          (this.context.characterId() !== selectedCharacter &&
            this.context.characterId() !== character.id)
        ) {
          return;
        }
        this.characters.update((items) =>
          items.map((item) => (item.id === character.id ? value : item)),
        );
        this.editName = value.name;
        this.editMining =
          value.professions?.find((profession) => profession.profession === 'Mining')?.skillLevel ??
          1;
        this.editHerbalism =
          value.professions?.find((profession) => profession.profession === 'Herbalism')
            ?.skillLevel ?? 1;
        for (const profession of value.professions ?? []) {
          const key = this.goalKey(value.id, profession.profession);
          const goal = value.goals?.find((item) => item.profession === profession.profession);
          this.goalTargets[key] = goal?.targetSkill ?? profession.skillLevel;
          this.goalStrategies[key] = goal?.strategy ?? 'Balanced';
        }
        this.detailLoadedId.set(character.id);
        this.loadingCharacterId.set(null);
      },
      error: () => {
        if (
          request !== this.detailRequest ||
          this.expandedId() !== character.id ||
          (this.context.characterId() !== selectedCharacter &&
            this.context.characterId() !== character.id)
        ) {
          return;
        }
        this.loadingCharacterId.set(null);
        this.setCharacterMessage(character.id, 'Details could not be loaded. Try again.');
      },
    });
  }

  select(character: Character): void {
    this.context.selectCharacter(character.id);
  }

  setDefault(character: Character): void {
    const nextDefault = this.context.defaultCharacterId() === character.id ? null : character.id;
    if (this.context.setDefaultCharacter(nextDefault)) {
      this.notice.set(
        nextDefault === null
          ? 'Default character cleared.'
          : `${character.name} will be selected at startup.`,
      );
    }
  }

  closeDetails(): void {
    this.expandedId.set(null);
    this.detailLoadedId.set(null);
    this.loadingCharacterId.set(null);
    this.detailRequest += 1;
  }

  rename(character: Character): void {
    if (!this.isDetailReady(character.id)) return;
    const name = this.editName.trim();
    if (!name) {
      this.setCharacterMessage(character.id, 'Enter a character name.');
      return;
    }
    this.api.updateCharacter(character.id, name).subscribe({
      next: (value) => {
        this.characters.update((items) =>
          items.map((item) => (item.id === character.id ? { ...item, name: value.name } : item)),
        );
        this.context.setCharacters(
          this.context
            .characters()
            .map((item) => (item.id === character.id ? { ...item, name: value.name } : item)),
          this.context.beginCharacterListRequest(),
        );
        this.setCharacterMessage(character.id, null, 'Character name saved.');
      },
      error: () => this.setCharacterMessage(character.id, 'The character name could not be saved.'),
    });
  }

  saveProfession(character: Character, profession: ProfessionName): void {
    if (!this.isDetailReady(character.id)) return;
    const skillLevel = profession === 'Mining' ? this.editMining : this.editHerbalism;
    if (!this.validSkill(skillLevel)) {
      this.setCharacterMessage(character.id, `Enter a ${profession} skill from 1 to 330.`);
      return;
    }
    const rankCap =
      character.professions?.find((item) => item.profession === profession)?.rankCap ?? null;
    this.api.setProfession(character.id, profession, skillLevel, rankCap).subscribe({
      next: () => {
        if (this.expandedId() === character.id) this.open(character);
        this.setCharacterMessage(character.id, null, `${profession} skill saved.`);
      },
      error: () =>
        this.setCharacterMessage(character.id, `${profession} skill could not be saved.`),
    });
  }

  saveGoal(character: Character, profession: string): void {
    if (!this.isDetailReady(character.id)) return;
    if (!this.hasProfession(character, profession)) {
      this.setCharacterMessage(
        character.id,
        'A goal can only be saved for an assigned profession.',
      );
      return;
    }
    const key = this.goalKey(character.id, profession);
    const targetSkill = this.goalTargets[key];
    if (!this.validSkill(targetSkill)) {
      this.setCharacterMessage(character.id, 'Enter a goal skill from 1 to 330.');
      return;
    }
    const strategy = this.goalStrategies[key] ?? 'Balanced';
    this.api.setGoal(character.id, profession, targetSkill, strategy).subscribe({
      next: () => {
        if (this.expandedId() === character.id) this.open(character);
        this.setCharacterMessage(character.id, null, `${profession} goal saved.`);
      },
      error: () => this.setCharacterMessage(character.id, `${profession} goal could not be saved.`),
    });
  }

  removeProfession(character: Character, profession: string): void {
    if (!this.isDetailReady(character.id)) return;
    if (
      !confirm(
        `Remove ${profession} from ${character.name}? This also deletes this character's ${profession} goal, if one exists. This cannot be undone.`,
      )
    ) {
      return;
    }
    this.api.removeProfession(character.id, profession).subscribe({
      next: () => {
        if (this.expandedId() === character.id) this.open(character);
        this.setCharacterMessage(character.id, null, `${profession} removed.`);
      },
      error: () => this.setCharacterMessage(character.id, `${profession} could not be removed.`),
    });
  }

  remove(character: Character): void {
    if (
      !confirm(
        `Delete ${character.name} and its professions, goals and inventory? This cannot be undone.`,
      )
    ) {
      return;
    }
    this.api.deleteCharacter(character.id).subscribe({
      next: () => {
        const updated = this.characters().filter((item) => item.id !== character.id);
        this.characters.set(updated);
        this.context.setCharacters(updated, this.context.beginCharacterListRequest());
        if (this.expandedId() === character.id) {
          this.expandedId.set(null);
          this.detailRequest += 1;
        }
        this.load();
      },
      error: () => this.setCharacterMessage(character.id, 'The character could not be deleted.'),
    });
  }

  hasProfession(character: Character, profession: string): boolean {
    return character.professions?.some((item) => item.profession === profession) ?? false;
  }

  skillFor(character: Character, profession: string): string {
    const skill = character.professions?.find((item) => item.profession === profession)?.skillLevel;
    return skill == null ? '--' : String(skill);
  }

  goalKey(characterId: string, profession: string): string {
    return `${characterId}:${profession}`;
  }

  private validSkill(value: number): boolean {
    return Number.isInteger(value) && value >= 1 && value <= 330;
  }

  private isDetailReady(characterId: string): boolean {
    return this.expandedId() === characterId && this.detailLoadedId() === characterId;
  }

  private setCharacterMessage(
    characterId: string,
    error: string | null,
    notice: string | null = null,
  ): void {
    this.characterErrors.update((current) => {
      const next = { ...current };
      delete next[characterId];
      return error ? { ...next, [characterId]: error } : next;
    });
    this.characterNotices.update((current) => {
      const next = { ...current };
      delete next[characterId];
      return notice ? { ...next, [characterId]: notice } : next;
    });
  }
}
