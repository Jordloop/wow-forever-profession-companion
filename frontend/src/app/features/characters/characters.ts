import { CommonModule } from '@angular/common';
import { Component, HostListener, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiService, type Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { formatMissing } from '../../shared/formatting';

interface ProfessionDraft {
  profession: string;
  skillLevel: number | null;
  rankCap: number | null;
  targetSkill: number | null;
  strategy: string | null;
  remove: boolean;
}

@Component({
  selector: 'app-characters-page',
  imports: [CommonModule, FormsModule],
  template: `
    <div class="toolbar">
      <h1>{{ workspace.title }}</h1>
      <button type="button" (click)="startCreate()" [disabled]="saving()">
        + Create character
      </button>
    </div>
    @if (listError()) {
      <p class="error" role="alert">
        {{ listError() }}
        <button type="button" (click)="load()" [disabled]="loading()">Retry</button>
      </p>
    }
    @if (context.defaultCharacterError()) {
      <p class="error" role="alert">{{ context.defaultCharacterError() }}</p>
    }
    <div class="layout">
      <section class="panel">
        <h2>Characters</h2>
        @if (loading() && !loaded()) {
          <p class="muted" role="status">Loading characters...</p>
        } @else if (loaded() && characters().length === 0 && !listError()) {
          <p class="muted">No characters yet.</p>
        } @else if (characters().length) {
          <div class="table-scroll">
            <table class="character-table">
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Professions</th>
                  <th scope="col">Default</th>
                </tr>
              </thead>
              <tbody>
                @for (character of characters(); track character.id) {
                  <tr [class.selected-row]="selectedId() === character.id">
                    <th scope="row">
                      <button
                        type="button"
                        class="row-select"
                        (click)="open(character)"
                        [disabled]="saving()"
                        [attr.aria-label]="'View ' + character.name"
                      >
                        {{ character.name }}
                        @if (context.characterId() === character.id) {
                          <span class="active-label">Active</span>
                        }
                      </button>
                    </th>
                    <td>
                      <button
                        type="button"
                        class="row-select"
                        (click)="open(character)"
                        [disabled]="saving()"
                        [attr.aria-label]="'View ' + character.name + ' details'"
                      >
                        @for (
                          profession of character.professions ?? [];
                          track profession.profession
                        ) {
                          <span class="profession-summary"
                            >{{ profession.profession }} · {{ profession.skillLevel }}</span
                          >
                        } @empty {
                          <span class="muted">--</span>
                        }
                      </button>
                    </td>
                    <td>
                      <button
                        type="button"
                        class="star-control"
                        [attr.aria-label]="
                          context.defaultCharacterId() === character.id
                            ? 'Clear default character'
                            : 'Set ' + character.name + ' as default'
                        "
                        [attr.aria-pressed]="context.defaultCharacterId() === character.id"
                        (click)="setDefault(character)"
                        [disabled]="saving()"
                      >
                        {{ context.defaultCharacterId() === character.id ? '★' : '☆' }}
                      </button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <p class="count muted">{{ characters().length }} characters</p>
        }
      </section>
      <section class="panel details">
        @if (creatingForm() || editing()) {
          <div class="heading">
            <h2>{{ creatingForm() ? 'Create character' : 'Edit character' }}</h2>
            <div class="actions">
              <button type="button" (click)="cancel()" [disabled]="saving()">Cancel</button>
              <button type="button" class="primary" (click)="save()" [disabled]="saving()">
                {{ saving() ? 'Saving...' : creatingForm() ? 'Create character' : 'Save changes' }}
              </button>
            </div>
          </div>
          @if (error()) {
            <p class="error" role="alert">{{ error() }}</p>
          }
          <label class="name-field"
            >Character name
            <input
              [(ngModel)]="draftName"
              name="characterName"
              maxlength="80"
              [disabled]="saving()"
            />
          </label>
          <h3>Professions</h3>
          <div class="table-scroll">
            <table class="editor-table">
              <thead>
                <tr>
                  <th scope="col">Profession</th>
                  <th scope="col">Skill</th>
                  <th scope="col">Target</th>
                  <th scope="col">Strategy</th>
                  <th scope="col">Remove</th>
                </tr>
              </thead>
              <tbody>
                @for (profession of draftProfessions; track profession.profession) {
                  <tr [class.pending-removal]="profession.remove">
                    <th scope="row">{{ profession.profession }}</th>
                    <td>
                      <input
                        type="number"
                        min="1"
                        max="330"
                        step="1"
                        [attr.aria-label]="profession.profession + ' skill'"
                        [(ngModel)]="profession.skillLevel"
                        [disabled]="saving() || profession.remove"
                      />
                    </td>
                    <td>
                      @if (creatingForm()) {
                        <span class="muted">--</span>
                      } @else {
                        <input
                          type="number"
                          min="1"
                          max="330"
                          step="1"
                          placeholder="--"
                          [attr.aria-label]="profession.profession + ' target'"
                          [(ngModel)]="profession.targetSkill"
                          [disabled]="saving() || profession.remove"
                        />
                      }
                    </td>
                    <td>
                      @if (creatingForm()) {
                        <span class="muted">--</span>
                      } @else {
                        <select
                          [attr.aria-label]="profession.profession + ' strategy'"
                          [(ngModel)]="profession.strategy"
                          [disabled]="saving() || profession.remove"
                        >
                          <option [ngValue]="null">--</option>
                          <option value="Balanced">Balanced</option>
                          <option value="Speed">Speed</option>
                          <option value="Economy">Economy</option>
                        </select>
                      }
                    </td>
                    <td>
                      <button
                        type="button"
                        class="remove-control"
                        [class.undo-control]="profession.remove"
                        [attr.aria-label]="
                          (profession.remove ? 'Undo removal of ' : 'Remove ') +
                          profession.profession
                        "
                        [title]="profession.remove ? 'Undo removal' : 'Mark for removal'"
                        (click)="profession.remove = !profession.remove"
                        [disabled]="saving()"
                      >
                        @if (profession.remove) {
                          <svg viewBox="0 0 24 24" aria-hidden="true">
                            <path d="M9 7 5 11l4 4M5 11h9a5 5 0 0 1 0 10" />
                          </svg>
                        } @else {
                          <svg viewBox="0 0 24 24" aria-hidden="true">
                            <path d="M4 7h16M9 7V4h6v3m3 0-1 13H7L6 7m4 3v7m4-7v7" />
                          </svg>
                        }
                      </button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          @if (pendingRemovals()) {
            <p class="removal-count">
              {{ pendingRemovals() }} pending removal(s). Existing goals for removed professions
              will also be deleted.
            </p>
          }
          @if (availableProfessions().length) {
            <div class="add-profession">
              <label
                >Profession
                <select [(ngModel)]="professionToAdd" [disabled]="saving()">
                  <option value="">Choose profession</option>
                  @for (profession of availableProfessions(); track profession) {
                    <option [value]="profession">{{ profession }}</option>
                  }
                </select>
              </label>
              <button
                type="button"
                (click)="addProfession()"
                [disabled]="!professionToAdd || saving()"
              >
                + Add profession
              </button>
            </div>
          }
        } @else if (selectedId(); as selected) {
          @if (detailLoading()) {
            <p class="muted" role="status">Loading character details...</p>
          } @else if (detailError()) {
            <p class="error" role="alert">
              {{ detailError() }} <button type="button" (click)="retryDetails()">Retry</button>
            </p>
          } @else if (detail(); as character) {
            <div class="heading">
              <h2>{{ character.name }}</h2>
              <div class="actions">
                <button type="button" (click)="startEdit()" [disabled]="saving()">Edit</button>
                <details class="action-menu">
                  <summary aria-label="Character actions">···</summary>
                  <div>
                    @if (context.characterId() !== selected) {
                      <button type="button" (click)="setActive(character)" [disabled]="saving()">
                        Set active character
                      </button>
                    }
                    <button
                      type="button"
                      class="danger"
                      (click)="remove(character)"
                      [disabled]="saving()"
                    >
                      Delete character
                    </button>
                  </div>
                </details>
              </div>
            </div>
            <p class="muted status-line">
              {{ context.characterId() === selected ? 'Active character' : 'Not active' }}
              ·
              {{ context.defaultCharacterId() === selected ? 'Default character' : 'Not default' }}
            </p>
            <h3>Professions</h3>
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th scope="col">Profession</th>
                    <th scope="col">Skill</th>
                    <th scope="col">Target</th>
                    <th scope="col">Strategy</th>
                  </tr>
                </thead>
                <tbody>
                  @for (profession of character.professions ?? []; track profession.profession) {
                    <tr>
                      <th scope="row">{{ profession.profession }}</th>
                      <td>{{ profession.skillLevel }}</td>
                      <td>
                        {{ formatMissing(goalFor(character, profession.profession)?.targetSkill) }}
                      </td>
                      <td>
                        {{ formatMissing(goalFor(character, profession.profession)?.strategy) }}
                      </td>
                    </tr>
                  } @empty {
                    <tr>
                      <td colspan="4" class="muted">No professions recorded.</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (error()) {
              <p class="error" role="alert">{{ error() }}</p>
            }
            <div class="links">
              <button
                type="button"
                (click)="viewWorkspace(character, 'professions')"
                [disabled]="saving()"
              >
                View Professions
              </button>
              <button
                type="button"
                (click)="viewWorkspace(character, 'inventory')"
                [disabled]="saving()"
              >
                View Inventory
              </button>
            </div>
          }
        } @else {
          <p class="muted">Select a character to view details.</p>
        }
        <div class="feedback" role="status" aria-live="polite">{{ notice() }}</div>
      </section>
    </div>
  `,
  styles: [
    `
      .toolbar,
      .heading,
      .actions,
      .add-profession {
        display: flex;
        align-items: center;
        gap: 8px;
      }
      .toolbar,
      .heading {
        justify-content: space-between;
      }
      .toolbar h1,
      .heading h2,
      h2 {
        margin: 0;
      }
      .layout {
        display: grid;
        grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
        gap: 12px;
        margin-top: 10px;
        align-items: start;
      }
      .panel {
        min-width: 0;
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 8px;
      }
      h2 {
        font-size: 15px;
      }
      h3 {
        font-size: 13px;
        border-top: 1px solid var(--border);
        padding-top: 10px;
        margin: 12px 0 6px;
      }
      .muted {
        color: var(--muted);
      }
      .error {
        color: var(--danger, #f88);
      }
      .count,
      .status-line,
      .removal-count,
      .feedback {
        font-size: 12px;
        margin: 6px 0;
      }
      .feedback {
        min-height: 16px;
        color: var(--muted);
      }
      .table-scroll {
        overflow: auto;
        max-height: min(54vh, 500px);
        overscroll-behavior: contain;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        text-align: left;
        font-size: 12px;
      }
      th,
      td {
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
      }
      thead th {
        position: sticky;
        top: 0;
        z-index: 1;
        background: var(--surface);
      }
      tbody th {
        font-weight: normal;
      }
      .character-table {
        table-layout: fixed;
      }
      .character-table th:first-child {
        width: 38%;
      }
      .character-table th:last-child {
        width: 58px;
      }
      .character-table tbody tr:hover,
      .character-table tbody tr:focus-within {
        background: var(--control);
      }
      .character-table tbody tr.selected-row {
        background: color-mix(in srgb, var(--accent) 12%, var(--surface));
      }
      .row-select {
        width: 100%;
        min-height: 25px;
        padding: 2px 3px;
        border: 0;
        background: transparent;
        text-align: left;
        cursor: pointer;
      }
      .profession-summary,
      .active-label {
        display: block;
      }
      .active-label {
        color: #8fb89a;
        font-size: 11px;
      }
      .star-control {
        width: 26px;
        min-height: 25px;
        padding: 1px;
        border: 0;
        background: transparent;
        color: var(--muted);
        font-size: 16px;
        line-height: 1;
        cursor: pointer;
      }
      .star-control[aria-pressed='true'] {
        color: var(--accent);
      }
      .name-field {
        display: block;
        font-size: 12px;
        margin-top: 10px;
      }
      .name-field input {
        display: block;
        width: min(100%, 300px);
        margin-top: 3px;
      }
      .editor-table {
        min-width: 490px;
        table-layout: fixed;
      }
      .editor-table th:last-child {
        width: 56px;
      }
      .editor-table input,
      .editor-table select {
        width: 100%;
        min-width: 0;
        height: 25px;
        margin: 0;
      }
      .pending-removal th {
        color: var(--muted);
        text-decoration: line-through;
      }
      .remove-control,
      .removal-count {
        color: #cc8b85;
      }
      .remove-control {
        width: 28px;
        height: 25px;
        padding: 4px;
        border: 0;
        background: transparent;
        cursor: pointer;
      }
      .remove-control:hover {
        background: var(--control);
      }
      .remove-control svg {
        width: 16px;
        height: 16px;
        fill: none;
        stroke: currentColor;
        stroke-width: 1.5;
        stroke-linecap: round;
        stroke-linejoin: round;
      }
      .undo-control {
        color: var(--muted);
      }
      .add-profession {
        margin-top: 8px;
        font-size: 12px;
        flex-wrap: wrap;
      }
      .action-menu {
        position: relative;
      }
      .action-menu summary {
        cursor: pointer;
        list-style: none;
        padding: 4px 8px;
        border: 1px solid var(--border);
        border-radius: 4px;
      }
      .action-menu div {
        position: absolute;
        z-index: 3;
        right: 0;
        min-width: 165px;
        padding: 4px;
        background: var(--surface);
        border: 1px solid var(--border);
      }
      .action-menu button {
        display: block;
        width: 100%;
        text-align: left;
      }
      .danger {
        color: #cc8b85;
      }
      .links {
        display: flex;
        gap: 8px;
        margin-top: 12px;
        padding-top: 8px;
        border-top: 1px solid var(--border);
      }
      .links button {
        border: 0;
        background: transparent;
        padding: 2px;
        color: var(--accent);
        cursor: pointer;
      }
      @media (max-width: 850px) {
        .layout {
          grid-template-columns: minmax(0, 1fr);
        }
      }
    `,
  ],
})
export class CharactersPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'characters')!;
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);
  readonly context = inject(ApplicationContext);
  readonly characters = signal<Character[]>([]);
  readonly selectedId = signal<string | null>(null);
  readonly detail = signal<Character | null>(null);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly listError = signal<string | null>(null);
  readonly detailLoading = signal(false);
  readonly detailError = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly editing = signal(false);
  readonly creatingForm = signal(false);
  readonly saving = signal(false);
  readonly supportedProfessions = ['Mining', 'Herbalism'];
  readonly formatMissing = formatMissing;
  draftName = '';
  draftProfessions: ProfessionDraft[] = [];
  professionToAdd = '';
  private listRequest = 0;
  private detailRequest = 0;

  constructor() {
    this.load();
  }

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
          if (!this.selectedId() && !this.creatingForm() && value.length) {
            this.open(value.find((item) => item.id === this.context.characterId()) ?? value[0]);
          }
        } else {
          this.listError.set('Character list changed while loading. Retry to refresh.');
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

  canLeave(): boolean {
    if (this.saving()) return false;
    return (
      !(this.editing() || this.creatingForm()) || confirm('Discard unsaved character changes?')
    );
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    if (!this.editing() && !this.creatingForm() && !this.saving()) return;
    event.preventDefault();
    event.returnValue = '';
  }

  open(character: Character): void {
    if (this.selectedId() === character.id && !this.creatingForm()) return;
    if (!this.canLeave()) return;
    this.editing.set(false);
    this.creatingForm.set(false);
    this.selectedId.set(character.id);
    this.fetchDetails(character.id);
  }

  retryDetails(): void {
    const id = this.selectedId();
    if (id) this.fetchDetails(id);
  }

  private fetchDetails(id: string): void {
    const request = ++this.detailRequest;
    this.detail.set(null);
    this.detailError.set(null);
    this.error.set(null);
    this.detailLoading.set(true);
    this.api.character(id).subscribe({
      next: (value) => {
        if (request !== this.detailRequest || this.selectedId() !== id) return;
        this.detail.set(value);
        this.detailLoading.set(false);
      },
      error: () => {
        if (request !== this.detailRequest || this.selectedId() !== id) return;
        this.detailLoading.set(false);
        this.detailError.set('Details could not be loaded.');
      },
    });
  }

  startCreate(): void {
    if (!this.canLeave()) return;
    this.detailRequest++;
    this.editing.set(false);
    this.creatingForm.set(true);
    this.draftName = '';
    this.draftProfessions = [];
    this.professionToAdd = '';
    this.error.set(null);
    this.notice.set(null);
  }

  startEdit(): void {
    const character = this.detail();
    if (!character) return;
    this.draftName = character.name;
    this.draftProfessions = (character.professions ?? []).map((profession) => {
      const goal = this.goalFor(character, profession.profession);
      return {
        ...profession,
        targetSkill: goal?.targetSkill ?? null,
        strategy: goal?.strategy ?? null,
        remove: false,
      };
    });
    this.professionToAdd = '';
    this.error.set(null);
    this.notice.set(null);
    this.editing.set(true);
  }

  cancel(): void {
    if (this.saving()) return;
    this.editing.set(false);
    this.creatingForm.set(false);
    this.error.set(null);
  }

  availableProfessions(): string[] {
    return this.supportedProfessions.filter(
      (name) => !this.draftProfessions.some((item) => item.profession === name),
    );
  }

  addProfession(): void {
    if (!this.availableProfessions().includes(this.professionToAdd)) return;
    this.draftProfessions.push({
      profession: this.professionToAdd,
      skillLevel: 1,
      rankCap: null,
      targetSkill: null,
      strategy: null,
      remove: false,
    });
    this.professionToAdd = '';
  }

  pendingRemovals(): number {
    return this.draftProfessions.filter((item) => item.remove).length;
  }

  save(): void {
    this.error.set(null);
    if (!this.draftName.trim() || this.draftName.trim().length > 80) {
      this.error.set('Enter a character name of at most 80 characters.');
      return;
    }
    const included = this.draftProfessions.filter((item) => !item.remove);
    if (this.creatingForm() && !included.length) {
      this.error.set('Select at least one profession.');
      return;
    }
    for (const item of included) {
      if (
        !this.validSkill(item.skillLevel) ||
        (item.rankCap !== null && item.skillLevel! > item.rankCap)
      ) {
        this.error.set(
          `Enter a valid ${item.profession} skill from 1 to 330, not exceeding its known rank cap.`,
        );
        return;
      }
      if (
        (item.targetSkill === null) !== (item.strategy === null) ||
        (item.targetSkill !== null &&
          (!this.validSkill(item.targetSkill) ||
            !['Balanced', 'Speed', 'Economy'].includes(item.strategy ?? '')))
      ) {
        this.error.set(
          `Enter both a valid target and strategy for ${item.profession}, or leave both unknown.`,
        );
        return;
      }
    }
    const creating = this.creatingForm();
    const id = this.selectedId();
    if (!creating && (!id || !this.editing() || this.detail()?.id !== id)) return;
    const original = this.detail();
    const changes = this.draftProfessions.flatMap((item) => {
      const previous = original?.professions?.find((value) => value.profession === item.profession);
      const goal = original && this.goalFor(original, item.profession);
      if (item.remove && !previous) return [];
      if (
        !item.remove &&
        previous &&
        previous.skillLevel === item.skillLevel &&
        previous.rankCap === item.rankCap &&
        (goal?.targetSkill ?? null) === item.targetSkill &&
        (goal?.strategy ?? null) === item.strategy
      )
        return [];
      return [{ ...item, clearGoal: !!goal && item.targetSkill === null && !item.remove }];
    });
    this.saving.set(true);
    const request = creating
      ? this.api.createCharacter(
          this.draftName.trim(),
          included.map((item) => ({
            profession: item.profession,
            skillLevel: item.skillLevel!,
            rankCap: item.rankCap,
          })),
        )
      : this.api.updateCharacterProfile(id!, this.draftName.trim(), changes);
    request.subscribe({
      next: (result) => {
        this.saving.set(false);
        this.creatingForm.set(false);
        this.editing.set(false);
        this.selectedId.set(result.id);
        this.notice.set(creating ? 'Character created.' : 'Changes saved.');
        this.fetchDetails(result.id);
        this.load();
      },
      error: () => {
        this.saving.set(false);
        this.error.set(
          'Changes could not be saved. Your edits are retained; check the details and try again.',
        );
      },
    });
  }

  private validSkill(value: number | null): boolean {
    return value !== null && Number.isInteger(value) && value >= 1 && value <= 330;
  }

  goalFor(character: Character, profession: string) {
    return character.goals?.find((item) => item.profession === profession);
  }

  setDefault(character: Character): void {
    this.context.setDefaultCharacter(
      this.context.defaultCharacterId() === character.id ? null : character.id,
    );
  }

  setActive(character: Character): void {
    this.context.selectCharacter(character.id);
    this.notice.set('Active character changed.');
  }

  viewWorkspace(character: Character, workspace: 'professions' | 'inventory'): void {
    if (
      this.context.characterId() !== character.id &&
      !confirm(`Set ${character.name} as the active character and open ${workspace}?`)
    )
      return;
    this.context.selectCharacter(character.id);
    void this.router.navigateByUrl('/' + workspace);
  }

  remove(character: Character): void {
    if (
      !confirm(
        `Delete ${character.name} and its professions, goals and inventory? This cannot be undone.`,
      )
    )
      return;
    this.saving.set(true);
    this.api.deleteCharacter(character.id).subscribe({
      next: () => {
        this.saving.set(false);
        const remaining = this.characters().filter((item) => item.id !== character.id);
        this.characters.set(remaining);
        this.context.setCharacters(remaining, this.context.beginCharacterListRequest());
        this.detailRequest++;
        this.selectedId.set(null);
        this.detail.set(null);
        this.notice.set('Character deleted.');
        this.load();
      },
      error: () => {
        this.saving.set(false);
        this.error.set('The character could not be deleted.');
      },
    });
  }
}
