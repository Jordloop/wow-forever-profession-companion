import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import {
  ApiService,
  type EffectiveReferenceField,
  type ProfessionRecipe,
  type RecipeMaterial,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { SourceAttribution, type DataSource } from '../../shared/source-attribution';

@Component({
  selector: 'app-professions-page',
  imports: [CommonModule, SourceAttribution],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (loading()) {
      <section class="panel" role="status">Loading profession data…</section>
    }
    @if (error()) {
      <section class="panel error" role="alert">{{ error() }}</section>
    }
    @if (!context.characterId()) {
      <section class="panel">
        Select a character to view personalized profession reference data.
      </section>
    }
    <div class="tabs">
      <button (click)="choose('Mining')">Mining</button>
      <button (click)="choose('Herbalism')">Herbalism</button>
    </div>
    @for (recipe of recipes(); track recipe.id) {
      <section class="panel">
        <strong>{{ recipe.name || 'Unknown recipe' }}</strong>
        <p>
          Learned skill: {{ recipe.learnedSkill ?? 'Unknown' }} · Output:
          {{ recipe.outputQuantity ?? 'Unknown' }} {{ recipe.outputItemName ?? 'Unknown item' }}
        </p>
        <app-source-attribution [sources]="providerSources(recipe.outputItemSourceProvider)" />
        <small>
          Item source {{ recipe.outputItemSourceProvider || 'unknown' }} · Observed
          {{ recipe.outputItemSourceObservedAt || 'unknown' }} · Retrieved
          {{ recipe.outputItemRetrievedAt || 'unknown' }}
        </small>
        @for (field of recipeFieldEntries(recipe.effectiveFields); track field.name) {
          <div class="field-detail">
            {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
              field.value.precedence
            }}
            · {{ field.value.verificationStatus }})
            @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
              <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
            }
            <app-source-attribution [sources]="sourceNames(field.value)" />
          </div>
        }
        <button (click)="showMaterials(recipe.id)">Show materials</button>
        @if (selectedRecipe() === recipe.id) {
          @for (material of materials(); track material.itemId) {
            <div>
              {{ material.quantity ?? 'Unknown' }} × {{ material.name }}
              <app-source-attribution [sources]="providerSources(material.itemSourceProvider)" />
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
                [sources]="sourceNames(material.effectiveFields['quantity'])"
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
        @for (field of referenceFieldEntries(reference.fields); track field.name) {
          <div class="field-detail">
            {{ field.name }}: {{ displayValue(field.value.effectiveValue) }} ({{
              field.value.precedence
            }}
            · {{ field.value.verificationStatus }})
            @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
              <span>Source: {{ displayValue(field.value.sourceValue) }}</span>
            }
            <app-source-attribution [sources]="sourceNames(field.value)" />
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
      .tabs {
        display: flex;
        gap: 8px;
        margin: 10px 0;
      }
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
  readonly profession = signal('Mining');
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly recipes = signal<ProfessionRecipe[]>([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly materials = signal<RecipeMaterial[]>([]);
  readonly referenceData = signal<
    Array<{
      subjectType: string;
      contextKey: string;
      subjectKey: string;
      displayName: string | null;
      sourceDisplayName: string | null;
      minimumSkill: number | null;
      rankCap: number | null;
      eligibilityStatus: string;
      verificationStatus: string | null;
      provenance: string | null;
      fields: Record<string, EffectiveReferenceField>;
    }>
  >([]);

  constructor() {
    this.load('Mining');
  }

  choose(profession: string) {
    this.profession.set(profession);
    this.load(profession);
  }

  showMaterials(recipeId: string) {
    this.selectedRecipe.set(recipeId);
    this.error.set(null);
    this.api.recipeMaterials(recipeId).subscribe({
      next: (value) => this.materials.set(value),
      error: () => this.error.set('Recipe materials could not be loaded. Try again.'),
    });
  }

  load(profession: string) {
    this.loading.set(true);
    this.error.set(null);
    let remaining = 2;
    const finished = () => {
      remaining -= 1;
      if (remaining === 0) this.loading.set(false);
    };
    this.api.recipes(profession).subscribe({
      next: (value) => {
        this.recipes.set(value);
        finished();
      },
      error: () => {
        this.error.set('Recipes could not be loaded. Try again.');
        finished();
      },
    });
    this.api.professionReference(profession).subscribe({
      next: (value) => {
        this.referenceData.set(value);
        finished();
      },
      error: () => {
        this.error.set('Profession reference data could not be loaded. Try again.');
        finished();
      },
    });
  }

  recipeFieldEntries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }

  referenceFieldEntries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }

  sourceNames(field: EffectiveReferenceField | undefined): readonly DataSource[] {
    if (!field) return [];
    return field.sources.some(
      (source) =>
        source.provider?.toUpperCase() === 'FOREVERDB' ||
        source.provenance?.toUpperCase().includes('FOREVERDB'),
    )
      ? ['foreverdb']
      : [];
  }

  providerSources(provider: string | null): readonly DataSource[] {
    return provider?.toUpperCase() === 'FOREVERDB' ? ['foreverdb'] : [];
  }

  displayValue(value: unknown) {
    return value === null || value === undefined || value === '' ? 'Unknown' : String(value);
  }
}
