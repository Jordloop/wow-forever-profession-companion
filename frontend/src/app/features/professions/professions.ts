import { Component, effect, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import {
  ApiService,
  type EffectiveReferenceField,
  type ProfessionReference,
  type ProfessionRecipe,
  type RecipeMaterial,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import {
  SourceAttribution,
  sourceAttribution,
  sourceAttributionForSources,
} from '../../shared/source-attribution';

@Component({
  selector: 'app-professions-page',
  imports: [CommonModule, SourceAttribution],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">Select a character before opening profession features.</section>
    } @else {
      @if (loading()) {
        <section class="panel" role="status">Loading profession data…</section>
      }
      @if (error()) {
        <section class="panel error" role="alert">{{ error() }}</section>
      }
      <div class="tabs" role="group" aria-label="Profession">
        <button
          type="button"
          [class.primary]="profession() === 'Mining'"
          [attr.aria-pressed]="profession() === 'Mining'"
          (click)="choose('Mining')"
        >
          Mining
        </button>
        <button
          type="button"
          [class.primary]="profession() === 'Herbalism'"
          [attr.aria-pressed]="profession() === 'Herbalism'"
          (click)="choose('Herbalism')"
        >
          Herbalism
        </button>
      </div>
      @for (recipe of recipes(); track recipe.id) {
        <section class="panel">
          <strong>{{ recipe.name || 'Unknown recipe' }}</strong>
          <p>
            Learned skill: {{ recipe.learnedSkill ?? 'Unknown' }} · Output:
            {{ recipe.outputQuantity ?? 'Unknown' }} {{ recipe.outputItemName ?? 'Unknown item' }}
          </p>
          <app-source-attribution
            [sources]="attributionForProvider(recipe.outputItemSourceProvider)"
          />
          <small>
            Item source {{ recipe.outputItemSourceProvider || 'unknown' }} · Observed
            {{ recipe.outputItemSourceObservedAt || 'unknown' }} · Retrieved
            {{ recipe.outputItemRetrievedAt || 'unknown' }}
          </small>
          @for (field of fieldEntries(recipe.effectiveFields); track field.name) {
            <div class="field-detail">
              {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
                field.value.precedence
              }}
              · {{ field.value.verificationStatus }})
              @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
                <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
              }
              <app-source-attribution [sources]="attributionForSources(field.value.sources)" />
            </div>
          }
          <button (click)="showMaterials(recipe.id)">Show materials</button>
          @if (selectedRecipe() === recipe.id) {
            @for (material of materials(); track material.itemId) {
              <div>
                {{ material.quantity ?? 'Unknown' }} × {{ material.name }}
                <app-source-attribution
                  [sources]="attributionForProvider(material.itemSourceProvider)"
                />
                <small>
                  Item source {{ material.itemSourceProvider || 'unknown' }} · Observed
                  {{ material.itemSourceObservedAt || 'unknown' }} · Retrieved
                  {{ material.itemRetrievedAt || 'unknown' }}
                </small>
                @if (material.effectiveFields['quantity']?.sourceValue !== null) {
                  <small
                    >Source quantity: {{ material.effectiveFields['quantity']?.sourceValue }}</small
                  >
                }
                <small>
                  {{ material.effectiveFields['quantity']?.precedence }} ·
                  {{ material.effectiveFields['quantity']?.verificationStatus }}
                </small>
                <app-source-attribution
                  [sources]="
                    attributionForSources(material.effectiveFields['quantity']?.sources ?? [])
                  "
                />
              </div>
            }
          }
        </section>
      }
      <h2>Training and gathering reference</h2>
      @for (
        reference of referenceData();
        track reference.subjectType + reference.contextKey + reference.subjectKey
      ) {
        <section class="panel">
          <strong>{{
            reference.displayName || reference.sourceDisplayName || reference.subjectKey
          }}</strong>
          <p>
            Minimum skill: {{ reference.minimumSkill ?? 'Unknown' }}
            @if (reference.subjectType === 'training') {
              · Rank cap: {{ reference.rankCap ?? 'Unknown' }}
            }
            @if (reference.subjectType === 'gathering') {
              · Eligibility: {{ reference.eligibilityStatus }}
            }
          </p>
          @if (!reference.displayName && reference.sourceDisplayName) {
            <small>Source label is evidence only; no eligible effective label is available.</small>
          }
          @for (field of fieldEntries(reference.fields); track field.name) {
            <div class="field-detail">
              {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
                field.value.precedence
              }}
              · {{ field.value.verificationStatus }})
              @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
                <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
              }
              <app-source-attribution [sources]="attributionForSources(field.value.sources)" />
            </div>
          }
        </section>
      }
    }
  `,
  styles: [
    `
      .field-detail {
        border-top: 1px solid var(--border);
        padding: 8px 0;
      }
      .field-detail span {
        display: block;
        color: var(--muted);
      }
      .error {
        color: var(--danger, #f88);
      }
    `,
  ],
})
export class ProfessionsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'professions')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  readonly attributionForProvider = sourceAttribution;
  readonly attributionForSources = sourceAttributionForSources;
  readonly profession = signal('Mining');
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly recipes = signal<ProfessionRecipe[]>([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly materials = signal<RecipeMaterial[]>([]);
  readonly referenceData = signal<ProfessionReference[]>([]);
  private loadRequest = 0;
  private materialsRequest = 0;

  constructor() {
    effect(() => {
      const characterId = this.context.characterId();
      const profession = this.profession();
      this.clearData();
      if (characterId) this.load(profession, characterId);
    });
  }

  choose(profession: string) {
    this.profession.set(profession);
    this.selectedRecipe.set(null);
    this.materials.set([]);
    this.recipes.set([]);
    this.referenceData.set([]);
  }

  showMaterials(recipeId: string) {
    const characterId = this.context.characterId();
    if (!characterId || !this.recipes().some((recipe) => recipe.id === recipeId)) return;
    const request = ++this.materialsRequest;
    const profession = this.profession();
    this.selectedRecipe.set(recipeId);
    this.materials.set([]);
    this.error.set(null);
    this.api.recipeMaterials(recipeId).subscribe({
      next: (value) => {
        if (
          request !== this.materialsRequest ||
          this.context.characterId() !== characterId ||
          this.selectedRecipe() !== recipeId ||
          this.profession() !== profession
        ) {
          return;
        }
        this.materials.set(value);
      },
      error: () => {
        if (
          request === this.materialsRequest &&
          this.context.characterId() === characterId &&
          this.selectedRecipe() === recipeId &&
          this.profession() === profession
        ) {
          this.error.set('Recipe materials could not be loaded. Try again.');
        }
      },
    });
  }

  load(profession: string, characterId = this.context.characterId()) {
    if (!characterId) {
      this.clearData();
      return;
    }
    const request = ++this.loadRequest;
    this.loading.set(true);
    this.error.set(null);
    let remaining = 2;
    const finished = () => {
      if (
        request !== this.loadRequest ||
        characterId !== this.context.characterId() ||
        profession !== this.profession()
      ) {
        return;
      }
      remaining -= 1;
      if (remaining === 0) this.loading.set(false);
    };
    this.api.recipes(profession).subscribe({
      next: (value) => {
        if (
          request !== this.loadRequest ||
          characterId !== this.context.characterId() ||
          profession !== this.profession()
        ) {
          return;
        }
        this.recipes.set(value);
        finished();
      },
      error: () => {
        if (
          request !== this.loadRequest ||
          characterId !== this.context.characterId() ||
          profession !== this.profession()
        ) {
          return;
        }
        this.error.set('Recipes could not be loaded. Try again.');
        finished();
      },
    });
    this.api.professionReference(profession).subscribe({
      next: (value) => {
        if (
          request !== this.loadRequest ||
          characterId !== this.context.characterId() ||
          profession !== this.profession()
        ) {
          return;
        }
        this.referenceData.set(value);
        finished();
      },
      error: () => {
        if (request !== this.loadRequest || profession !== this.profession()) return;
        this.error.set('Profession reference data could not be loaded. Try again.');
        finished();
      },
    });
  }

  fieldEntries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }

  displayValue(value: unknown) {
    return value === null || value === undefined || value === '' ? 'Unknown' : String(value);
  }

  private clearData() {
    this.loadRequest += 1;
    this.materialsRequest += 1;
    this.loading.set(false);
    this.error.set(null);
    this.recipes.set([]);
    this.referenceData.set([]);
    this.selectedRecipe.set(null);
    this.materials.set([]);
  }
}
