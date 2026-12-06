import { Component, effect, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { FormsModule } from '@angular/forms';
import {
  ApiService,
  type Character,
  type EffectiveReferenceField,
  type ProfessionReference,
  type ProfessionRecipe,
  type RecipeMaterial,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { formatCount, formatMissing } from '../../shared/formatting';
import { SourceAttribution } from '../../shared/source-attribution';
import { InventoryDrafts } from '../inventory/inventory-drafts';
import {
  ActivityDetails,
  eligibility,
  fieldSources,
  providerSources,
  recipeOutput,
  referenceName,
} from './activity-details';

type Profession = string;
const CAPABILITIES: Record<Profession, { recipes: boolean; gathering: boolean }> = {
  Mining: { recipes: true, gathering: true },
  Herbalism: { recipes: false, gathering: true },
};
const PAGE_SIZE = 25;

@Component({
  selector: 'app-professions-page',
  imports: [FormsModule, SourceAttribution, ActivityDetails],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <p class="muted">No character selected; inventory-aware values are unavailable.</p>
    }
    <div class="tabs" role="group" aria-label="Profession">
      @for (name of professionOptions(); track name) {
        <button
          type="button"
          [class.primary]="profession() === name"
          [attr.aria-pressed]="profession() === name"
          (click)="choose(name)"
        >
          {{ name }}
        </button>
      }
    </div>
    <section class="panel summary">
      <h2>{{ profession() }}</h2>
      @if (characterLoading()) {
        <span role="status">Loading character skills…</span>
      } @else if (characterError()) {
        <span role="alert">{{ characterError() }}</span>
        <button type="button" (click)="loadCharacter()">Retry character skills</button>
      } @else if (character(); as selectedCharacter) {
        <span>Skill: {{ characterSkill(selectedCharacter) }}</span>
      }
      @for (rank of training(); track rank.contextKey + rank.subjectKey) {
        <details class="rank">
          <summary>{{ referenceName(rank) }}: {{ rankRange(rank) }}</summary>
          <div>
            @for (field of fieldEntries(rank.fields); track field.name) {
              <div>
                {{ field.name }}: {{ formatMissing(field.value.effectiveValue) }} ·
                {{ field.value.precedence }} · {{ field.value.verificationStatus }}
                @if (field.value.sourceValue != null) {
                  · Source: {{ formatMissing(field.value.sourceValue) }}
                }
                <app-source-attribution
                  [sources]="fieldSources(field.value)"
                  [providerSources]="providerSources(field.value)"
                />
                @for (assertion of field.value.assertions; track $index) {
                  <div>
                    Correction: {{ formatMissing(assertion.value) }} ·
                    {{ formatMissing(assertion.evidenceKind) }}
                    @if (assertion.evidenceUrl) {
                      <a [href]="assertion.evidenceUrl" target="_blank" rel="noopener noreferrer"
                        >Evidence</a
                      >
                    }
                    {{ formatMissing(assertion.evidenceNote) }}
                  </div>
                }
              </div>
            }
          </div>
        </details>
      }
    </section>
    @if (loading()) {
      <p role="status">Loading profession data…</p>
    }
    @if (error()) {
      <div class="panel error" role="alert">
        {{ error() }}
        <button type="button" (click)="load(profession())" [disabled]="loading()">
          Retry profession data
        </button>
      </div>
    }
    <div
      class="workspace-grid"
      [class.hybrid]="capabilities().recipes && capabilities().gathering"
      [class.crafting-only]="capabilities().recipes && !capabilities().gathering"
    >
      @if (capabilities().recipes) {
        <section class="panel">
          <h2>Recipes</h2>
          <label
            >Filter recipes
            <input
              type="search"
              [ngModel]="recipeFilter()"
              (ngModelChange)="setRecipeFilter($event)"
              placeholder="Filter recipes…"
            />
          </label>
          @if (!loading() && !error() && filteredRecipes().length === 0) {
            <p>
              {{
                recipeFilter().trim()
                  ? 'No recipes match this filter.'
                  : 'No recipe reference is available for this profession.'
              }}
            </p>
          } @else if (filteredRecipes().length) {
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>Recipe</th>
                    <th>Skill</th>
                    <th>Output</th>
                  </tr>
                </thead>
                <tbody>
                  @for (recipe of visibleRecipes(); track recipe.id) {
                    <tr [class.selected-row]="selectedRecipe() === recipe.id">
                      <td>
                        <button
                          class="row-select"
                          type="button"
                          [attr.aria-pressed]="selectedRecipe() === recipe.id"
                          (click)="showMaterials(recipe.id)"
                        >
                          {{ formatMissing(recipe.name) }}
                        </button>
                      </td>
                      <td>{{ count(recipe.learnedSkill) }}</td>
                      <td>{{ output(recipe) }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <nav class="pagination" aria-label="Recipes pagination">
              <span>{{ filteredRecipes().length }} recipes</span>
              <div>
                <button
                  type="button"
                  [disabled]="recipePage() === 0"
                  (click)="recipePage.set(recipePage() - 1)"
                >
                  Previous
                </button>
                Page {{ recipePage() + 1 }} of {{ pageCount(filteredRecipes().length) }}
                <button
                  type="button"
                  [disabled]="recipePage() + 1 >= pageCount(filteredRecipes().length)"
                  (click)="recipePage.set(recipePage() + 1)"
                >
                  Next
                </button>
              </div>
            </nav>
          }
        </section>
      }
      @if (capabilities().gathering) {
        <section class="panel">
          <h2>Gathering</h2>
          <label
            >Filter gathering
            <input
              type="search"
              [ngModel]="gatheringFilter()"
              (ngModelChange)="setGatheringFilter($event)"
              placeholder="Filter resources…"
            />
          </label>
          @if (!loading() && !error() && filteredGathering().length === 0) {
            <p>
              {{
                gatheringFilter().trim()
                  ? 'No resources match this filter.'
                  : 'No gathering reference is available for this profession.'
              }}
            </p>
          } @else if (filteredGathering().length) {
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>Resource</th>
                    <th>Min. skill</th>
                    <th>Eligibility</th>
                  </tr>
                </thead>
                <tbody>
                  @for (
                    resource of visibleGathering();
                    track resource.contextKey + resource.subjectKey
                  ) {
                    <tr [class.selected-row]="selectedReference() === resource">
                      <td>
                        <button
                          class="row-select"
                          type="button"
                          [attr.aria-pressed]="selectedReference() === resource"
                          (click)="selectReference(resource)"
                        >
                          {{ referenceName(resource) }}
                        </button>
                      </td>
                      <td>{{ count(resource.minimumSkill) }}</td>
                      <td>{{ eligibility(resource) }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <nav class="pagination" aria-label="Gathering pagination">
              <span>{{ filteredGathering().length }} resources</span>
              <div>
                <button
                  type="button"
                  [disabled]="gatheringPage() === 0"
                  (click)="gatheringPage.set(gatheringPage() - 1)"
                >
                  Previous
                </button>
                Page {{ gatheringPage() + 1 }} of {{ pageCount(filteredGathering().length) }}
                <button
                  type="button"
                  [disabled]="gatheringPage() + 1 >= pageCount(filteredGathering().length)"
                  (click)="gatheringPage.set(gatheringPage() + 1)"
                >
                  Next
                </button>
              </div>
            </nav>
          }
        </section>
      }
      <section class="panel activity">
        <app-activity-details
          [recipe]="selectedRecipeRecord()"
          [reference]="selectedReference()"
          [materials]="materials()"
          [materialsLoading]="materialsLoading()"
          [materialsError]="materialsError()"
          [character]="character()"
        />
        @if (materialsError() && selectedRecipe()) {
          <button type="button" (click)="showMaterials(selectedRecipe()!)">Retry materials</button>
        }
      </section>
    </div>
  `,
  styles: [
    `
      :host {
        display: block;
        min-width: 0;
      }
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 10px 12px;
        margin: 8px 0;
        min-width: 0;
      }
      .summary {
        display: flex;
        gap: 8px 16px;
        align-items: baseline;
        flex-wrap: wrap;
      }
      h2 {
        margin: 0 0 6px;
        font-size: 15px;
      }
      .summary h2 {
        margin: 0;
      }
      .rank {
        font-size: 12px;
      }
      summary {
        cursor: pointer;
      }
      .workspace-grid {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 0 8px;
      }
      .hybrid .activity {
        grid-column: 1 / -1;
      }
      .crafting-only {
        grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
      }
      label {
        display: block;
        font-size: 12px;
        margin-bottom: 6px;
      }
      label input {
        display: block;
        width: 100%;
        margin-top: 3px;
      }
      .table-scroll {
        max-height: min(42vh, 360px);
        overflow: auto;
        overscroll-behavior: contain;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        table-layout: fixed;
        font-size: 12px;
      }
      th,
      td {
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
        overflow-wrap: anywhere;
      }
      thead th {
        position: sticky;
        top: 0;
        z-index: 1;
        background: var(--surface);
      }
      th:first-child {
        width: 50%;
      }
      tbody tr:hover,
      tbody tr:focus-within {
        background: var(--control);
      }
      tbody tr.selected-row {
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
      .row-select:focus-visible {
        outline: 2px solid var(--accent);
        outline-offset: -2px;
      }
      .pagination {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 6px;
        margin-top: 6px;
        font-size: 12px;
      }
      .pagination button {
        min-width: 28px;
        padding: 2px 6px;
      }
      .error {
        color: var(--danger, #f88);
      }
      @media (max-width: 800px) {
        .workspace-grid,
        .crafting-only {
          grid-template-columns: 1fr;
        }
        .hybrid .activity {
          grid-column: auto;
        }
      }
    `,
  ],
})
export class ProfessionsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'professions')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  private readonly drafts = inject(InventoryDrafts);
  private readonly route = inject(ActivatedRoute);
  readonly professions: Profession[] = ['Mining', 'Herbalism'];
  readonly profession = signal<Profession>('Mining');
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly recipes = signal<ProfessionRecipe[]>([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly selectedReference = signal<ProfessionReference | null>(null);
  readonly materials = signal<RecipeMaterial[]>([]);
  readonly materialsLoading = signal(false);
  readonly materialsError = signal<string | null>(null);
  readonly referenceData = signal<ProfessionReference[]>([]);
  readonly character = signal<Character | null>(null);
  readonly characterLoading = signal(false);
  readonly characterError = signal<string | null>(null);
  readonly recipeFilter = signal('');
  readonly gatheringFilter = signal('');
  readonly recipePage = signal(0);
  readonly gatheringPage = signal(0);
  readonly count = formatCount;
  readonly formatMissing = formatMissing;
  readonly referenceName = referenceName;
  readonly eligibility = eligibility;
  readonly output = recipeOutput;
  readonly fieldSources = fieldSources;
  readonly providerSources = providerSources;
  private loadRequest = 0;
  private materialsRequest = 0;
  private characterRequest = 0;
  private pendingRecipeId: string | null;
  private pendingResourceId: string | null;

  constructor() {
    const profession = this.route.snapshot.queryParamMap.get('profession');
    const recipeId = this.route.snapshot.queryParamMap.get('recipeId');
    const resourceId = this.route.snapshot.queryParamMap.get('resourceId');
    if (profession?.trim()) this.profession.set(profession.trim());
    this.pendingRecipeId = recipeId?.trim() || null;
    this.pendingResourceId = resourceId?.trim() || null;
    effect(() => {
      const characterId = this.context.characterId();
      this.drafts.savedVersionFor(characterId);
      this.loadCharacter(characterId);
    });
    effect(() => {
      const profession = this.profession();
      this.clearData();
      this.load(profession);
    });
  }

  capabilities() {
    return CAPABILITIES[this.profession()] ?? { recipes: true, gathering: true };
  }
  professionOptions(): Profession[] {
    return [...new Set([...this.professions, this.profession()])];
  }
  training() {
    return this.referenceData()
      .filter((item) => item.subjectType === 'training')
      .sort(
        (a, b) =>
          (a.rankCap ?? a.minimumSkill ?? Number.MAX_SAFE_INTEGER) -
          (b.rankCap ?? b.minimumSkill ?? Number.MAX_SAFE_INTEGER),
      );
  }
  rankRange(rank: ProfessionReference): string {
    return rank.minimumSkill == null
      ? this.count(rank.rankCap)
      : `${this.count(rank.minimumSkill)}–${this.count(rank.rankCap)}`;
  }
  filteredRecipes() {
    const filter = this.recipeFilter().trim().toLocaleLowerCase();
    return this.recipes().filter((item) => (item.name ?? '').toLocaleLowerCase().includes(filter));
  }
  filteredGathering() {
    const filter = this.gatheringFilter().trim().toLocaleLowerCase();
    return this.referenceData().filter(
      (item) =>
        item.subjectType === 'gathering' &&
        this.referenceName(item).toLocaleLowerCase().includes(filter),
    );
  }
  visibleRecipes() {
    return this.filteredRecipes().slice(
      this.recipePage() * PAGE_SIZE,
      (this.recipePage() + 1) * PAGE_SIZE,
    );
  }
  visibleGathering() {
    return this.filteredGathering().slice(
      this.gatheringPage() * PAGE_SIZE,
      (this.gatheringPage() + 1) * PAGE_SIZE,
    );
  }
  pageCount(count: number) {
    return Math.max(1, Math.ceil(count / PAGE_SIZE));
  }
  setRecipeFilter(value: string) {
    this.recipeFilter.set(value);
    this.recipePage.set(0);
  }
  setGatheringFilter(value: string) {
    this.gatheringFilter.set(value);
    this.gatheringPage.set(0);
  }
  selectedRecipeRecord() {
    return this.recipes().find((item) => item.id === this.selectedRecipe()) ?? null;
  }
  selectReference(reference: ProfessionReference) {
    this.materialsRequest++;
    this.selectedRecipe.set(null);
    this.selectedReference.set(reference);
    this.materials.set([]);
    this.materialsLoading.set(false);
    this.materialsError.set(null);
  }
  loadCharacter(characterId = this.context.characterId()): void {
    const request = ++this.characterRequest;
    this.character.set(null);
    this.characterError.set(null);
    this.characterLoading.set(!!characterId);
    if (!characterId) return;
    this.api.character(characterId).subscribe({
      next: (value) => {
        if (request !== this.characterRequest || this.context.characterId() !== characterId) return;
        this.character.set(value);
        this.characterLoading.set(false);
      },
      error: () => {
        if (request !== this.characterRequest || this.context.characterId() !== characterId) return;
        this.characterLoading.set(false);
        this.characterError.set('Character skills and inventory could not be loaded. Try again.');
      },
    });
  }
  characterSkill(character: Character): string {
    const skill = character.professions?.find((item) => item.profession === this.profession());
    if (!skill) return character.professions ? 'Not assigned' : '--';
    return `${this.count(skill.skillLevel)} / ${this.count(skill.rankCap)}`;
  }
  choose(profession: Profession) {
    if (this.profession() === profession) return;
    this.profession.set(profession);
    this.recipeFilter.set('');
    this.gatheringFilter.set('');
    this.recipePage.set(0);
    this.gatheringPage.set(0);
  }
  showMaterials(recipeId: string) {
    if (!this.recipes().some((recipe) => recipe.id === recipeId)) return;
    const request = ++this.materialsRequest;
    const profession = this.profession();
    this.selectedRecipe.set(recipeId);
    this.selectedReference.set(null);
    this.materials.set([]);
    this.materialsError.set(null);
    this.materialsLoading.set(true);
    this.api.recipeMaterials(recipeId).subscribe({
      next: (value) => {
        if (
          request !== this.materialsRequest ||
          this.selectedRecipe() !== recipeId ||
          this.profession() !== profession
        )
          return;
        this.materials.set(value);
        this.materialsLoading.set(false);
      },
      error: () => {
        if (
          request !== this.materialsRequest ||
          this.selectedRecipe() !== recipeId ||
          this.profession() !== profession
        )
          return;
        this.materialsError.set('Recipe materials could not be loaded.');
        this.materialsLoading.set(false);
      },
    });
  }
  load(profession: Profession) {
    const request = ++this.loadRequest;
    this.loading.set(true);
    this.error.set(null);
    let remaining = 2;
    const current = () => request === this.loadRequest && profession === this.profession();
    const finished = () => {
      if (current() && --remaining === 0) this.loading.set(false);
    };
    this.api.recipes(profession).subscribe({
      next: (value) => {
        if (!current()) return;
        this.recipes.set(value);
        if (this.pendingRecipeId) {
          if (value.some((recipe) => recipe.id === this.pendingRecipeId)) {
            const recipeId = this.pendingRecipeId;
            this.pendingRecipeId = null;
            this.showMaterials(recipeId);
          } else {
            this.error.set('The requested recipe is not available in this profession reference.');
          }
        }
        finished();
      },
      error: () => {
        if (!current()) return;
        this.error.set('Recipes could not be loaded. Try again.');
        finished();
      },
    });
    this.api.professionReference(profession).subscribe({
      next: (value) => {
        if (!current()) return;
        this.referenceData.set(value);
        if (this.pendingResourceId) {
          const resource = value.find(
            (item) =>
              item.subjectType === 'gathering' && item.subjectKey === this.pendingResourceId,
          );
          if (resource) {
            this.pendingResourceId = null;
            this.selectReference(resource);
          } else {
            this.error.set('The requested resource is not available in this profession reference.');
          }
        }
        finished();
      },
      error: () => {
        if (!current()) return;
        this.error.set('Profession reference data could not be loaded. Try again.');
        finished();
      },
    });
  }
  fieldEntries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }
  private clearData() {
    this.loadRequest++;
    this.materialsRequest++;
    this.loading.set(false);
    this.error.set(null);
    this.recipes.set([]);
    this.referenceData.set([]);
    this.selectedRecipe.set(null);
    this.selectedReference.set(null);
    this.materials.set([]);
    this.materialsLoading.set(false);
    this.materialsError.set(null);
  }
}
