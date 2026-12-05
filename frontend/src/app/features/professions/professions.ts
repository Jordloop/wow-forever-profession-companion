import { Component, effect, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import {
  ApiService,
  type Character,
  type EffectiveReferenceField,
  type ProviderSource,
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
  sourceAttributionForValue,
} from '../../shared/source-attribution';
import { formatDateTime, formatMissing } from '../../shared/formatting';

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
        <section class="panel error" role="alert">
          {{ error() }}
          <button type="button" (click)="load(profession())" [disabled]="loading()">
            Retry profession data
          </button>
        </section>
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
      <section class="panel">
        <h2>{{ profession() }}</h2>
        @if (characterLoading()) {
          <p role="status">Loading character skills…</p>
        } @else if (characterError()) {
          <p role="alert">{{ characterError() }}</p>
          <button type="button" (click)="loadCharacter()">Retry character skills</button>
        } @else if (character(); as selectedCharacter) {
          <p>Skill: {{ characterSkill(selectedCharacter) }}</p>
        }
      </section>
      <section class="panel">
        <h2>Recipes</h2>
        @if (!loading() && !error() && recipes().length === 0) {
          <p>No recipe reference is available for this profession.</p>
        }
        @for (recipe of recipes(); track recipe.id) {
          <div class="reference">
            <strong>{{ formatMissing(recipe.name) }}</strong>
            <p>
              Learned skill: {{ formatMissing(recipe.learnedSkill) }} · Output:
              {{ formatMissing(recipe.outputQuantity) }} {{ formatMissing(recipe.outputItemName) }}
            </p>
            <app-source-attribution
              [sources]="attributionForProvider(recipe.outputItemSourceProvider)"
            />
            <app-source-attribution
              [sources]="attributionForProvider(recipe.sourceProvider, recipe.provenance)"
              [providerSources]="recipe.sources ?? []"
            />
            <details>
              <summary>Recipe provenance and fields</summary>
              <small>
                Source classification {{ formatMissing(recipe.sourceClassification) }} · Skill
                thresholds {{ formatMissing(recipe.skillOrange) }} /
                {{ formatMissing(recipe.skillYellow) }} / {{ formatMissing(recipe.skillGreen) }} /
                {{ formatMissing(recipe.skillGrey) }} · Output quantity range
                {{ formatMissing(recipe.outputQuantityMin) }}–{{
                  formatMissing(recipe.outputQuantityMax)
                }}
                · Training
                {{
                  recipe.trainingRequirements?.length
                    ? recipe.trainingRequirements.join(', ')
                    : '--'
                }}
              </small>
              <app-source-attribution [sources]="[]" [providerSources]="recipe.sources ?? []" />
              <small>
                Item source {{ formatMissing(recipe.outputItemSourceProvider) }} · Observed
                <time
                  [attr.datetime]="recipe.outputItemSourceObservedAt"
                  [title]="recipe.outputItemSourceObservedAt"
                >
                  {{ dateTime(recipe.outputItemSourceObservedAt) }}
                </time>
                · Retrieved
                <time
                  [attr.datetime]="recipe.outputItemRetrievedAt"
                  [title]="recipe.outputItemRetrievedAt"
                >
                  {{ dateTime(recipe.outputItemRetrievedAt) }}
                </time>
              </small>
              @for (field of fieldEntries(recipe.effectiveFields); track field.name) {
                <div class="field-detail">
                  {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
                    field.value.precedence
                  }}
                  · {{ field.value.verificationStatus }})
                  @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
                    <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
                    <app-source-attribution
                      [sources]="
                        attributionForSources([
                          ...field.value.sources,
                          {
                            provider: field.value.sourceProvider,
                            provenance: field.value.provenance,
                          },
                        ])
                      "
                      [providerSources]="providerSourcesForSources(field.value.sources)"
                    />
                  } @else if (field.value.precedence === 'PRIMARY_SOURCE') {
                    <app-source-attribution
                      [sources]="
                        attributionForProvider(field.value.sourceProvider, field.value.provenance)
                      "
                      [providerSources]="providerSourcesForSources(field.value.sources)"
                    />
                  }
                </div>
              }
            </details>
            <button (click)="showMaterials(recipe.id)">Show materials</button>
            @if (selectedRecipe() === recipe.id) {
              @for (material of materials(); track material.itemId) {
                <div>
                  {{ formatMissing(material.quantity) }} × {{ material.name }}
                  <app-source-attribution
                    [sources]="attributionForProvider(material.itemSourceProvider)"
                    [providerSources]="material.sources ?? []"
                  />
                  <small>
                    Item source {{ formatMissing(material.itemSourceProvider) }} · Observed
                    <time
                      [attr.datetime]="material.itemSourceObservedAt"
                      [title]="material.itemSourceObservedAt"
                    >
                      {{ dateTime(material.itemSourceObservedAt) }}
                    </time>
                    · Retrieved
                    <time
                      [attr.datetime]="material.itemRetrievedAt"
                      [title]="material.itemRetrievedAt"
                    >
                      {{ dateTime(material.itemRetrievedAt) }}
                    </time>
                  </small>
                  @if (material.effectiveFields['quantity']; as quantityField) {
                    @if (quantityField.sourceValue != null) {
                      <small>Source quantity: {{ quantityField.sourceValue }}</small>
                    }
                    <small
                      >{{ quantityField.precedence }} ·
                      {{ quantityField.verificationStatus }}</small
                    >
                    @if (
                      quantityField.precedence === 'PRIMARY_SOURCE' ||
                      quantityField.sourceValue != null
                    ) {
                      <app-source-attribution
                        [sources]="
                          attributionForSources([
                            ...quantityField.sources,
                            {
                              provider: quantityField.sourceProvider,
                              provenance: quantityField.provenance,
                            },
                          ])
                        "
                        [providerSources]="providerSourcesForSources(quantityField.sources)"
                      />
                    }
                  }
                </div>
              }
            }
          </div>
        }
      </section>
      <section class="panel">
        <h2>Training and gathering reference</h2>
        @if (!loading() && !error() && referenceData().length === 0) {
          <p>No training or gathering reference is available for this profession.</p>
        }
        @for (
          reference of referenceData();
          track reference.subjectType + reference.contextKey + reference.subjectKey
        ) {
          <div class="reference">
            <strong>{{
              reference.displayName || reference.sourceDisplayName || reference.subjectKey
            }}</strong>
            <p>
              Minimum skill: {{ formatMissing(reference.minimumSkill) }}
              @if (reference.subjectType === 'training') {
                · Rank cap: {{ formatMissing(reference.rankCap) }}
              }
              @if (reference.subjectType === 'gathering') {
                · Eligibility: {{ reference.eligibilityStatus }}
              }
            </p>
            <app-source-attribution
              [sources]="effectiveSources(reference.fields)"
              [providerSources]="providerSourcesForFields(reference.fields)"
            />
            @if (!reference.displayName && reference.sourceDisplayName) {
              @if (reference.sourceDisplayNameFromCatalog) {
                <app-source-attribution
                  label="Catalog name source:"
                  [sources]="attributionForProvider(reference.itemSourceProvider)"
                />
              } @else {
                <app-source-attribution
                  label="Record name source:"
                  [sources]="
                    attributionForValue(
                      reference.fields['displayName']?.sources ?? [],
                      reference.sourceDisplayName
                    )
                  "
                  [providerSources]="
                    providerSourcesForSources(reference.fields['displayName']?.sources ?? [])
                  "
                />
              }
            }
            <details>
              <summary>Reference provenance and fields</summary>
              @if (!reference.displayName && reference.sourceDisplayName) {
                <small
                  >Source label is evidence only; no eligible effective label is available.</small
                >
              }
              @for (field of fieldEntries(reference.fields); track field.name) {
                <div class="field-detail">
                  {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
                    field.value.precedence
                  }}
                  · {{ field.value.verificationStatus }})
                  @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
                    <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
                    <app-source-attribution
                      [sources]="
                        attributionForSources([
                          ...field.value.sources,
                          {
                            provider: field.value.sourceProvider,
                            provenance: field.value.provenance,
                          },
                        ])
                      "
                      [providerSources]="providerSourcesForSources(field.value.sources)"
                    />
                  } @else if (field.value.precedence === 'PRIMARY_SOURCE') {
                    <app-source-attribution
                      [sources]="
                        attributionForProvider(field.value.sourceProvider, field.value.provenance)
                      "
                      [providerSources]="providerSourcesForSources(field.value.sources)"
                    />
                  }
                </div>
              }
            </details>
          </div>
        }
      </section>
    }
  `,
  styles: [
    `
      .field-detail {
        border-top: 1px solid var(--border);
        padding: 8px 0;
      }
      .reference {
        border-top: 1px solid var(--border);
        padding: 8px 0;
      }
      summary {
        cursor: pointer;
        margin: 6px 0;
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
  readonly dateTime = formatDateTime;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  readonly attributionForProvider = sourceAttribution;
  readonly attributionForSources = sourceAttributionForSources;
  readonly attributionForValue = sourceAttributionForValue;
  readonly profession = signal('Mining');
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly recipes = signal<ProfessionRecipe[]>([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly materials = signal<RecipeMaterial[]>([]);
  readonly referenceData = signal<ProfessionReference[]>([]);
  readonly character = signal<Character | null>(null);
  readonly characterLoading = signal(false);
  readonly characterError = signal<string | null>(null);
  private loadRequest = 0;
  private materialsRequest = 0;
  private characterRequest = 0;

  constructor() {
    effect(() => {
      const characterId = this.context.characterId();
      this.loadCharacter(characterId);
    });
    effect(() => {
      const characterId = this.context.characterId();
      const profession = this.profession();
      this.clearData();
      if (characterId) this.load(profession, characterId);
    });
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
        this.characterError.set('Character skills could not be loaded. Try again.');
      },
    });
  }

  characterSkill(character: Character): string {
    const skill = character.professions?.find((item) => item.profession === this.profession());
    if (!skill) return character.professions ? 'Not assigned' : '--';
    return `${skill.skillLevel} / ${formatMissing(skill.rankCap)}`;
  }

  choose(profession: string) {
    if (this.profession() === profession) return;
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

  effectiveSources(fields: Record<string, EffectiveReferenceField>) {
    return this.attributionForSources(
      Object.values(fields)
        .filter((field) => field.precedence === 'PRIMARY_SOURCE' && field.effectiveValue != null)
        .map((field) => ({ provider: field.sourceProvider, provenance: field.provenance })),
    );
  }

  providerSourcesForFields(fields: Record<string, EffectiveReferenceField>) {
    return this.providerSourcesForSources(Object.values(fields).flatMap((field) => field.sources));
  }

  providerSourcesForSources(sources: EffectiveReferenceField['sources']) {
    const unique = new Map<string, ProviderSource>();
    for (const source of sources) {
      for (const providerSource of source.sources ?? []) {
        unique.set(`${providerSource.key}|${providerSource.url}`, providerSource);
      }
    }
    return [...unique.values()];
  }

  displayValue(value: unknown) {
    return formatMissing(value);
  }

  readonly formatMissing = formatMissing;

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
