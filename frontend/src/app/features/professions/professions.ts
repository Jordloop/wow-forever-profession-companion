import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApiService } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { SourceAttribution, type DataSource } from '../../shared/source-attribution';
import type { EffectiveReferenceField } from '../../core/api.service';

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
        <strong>{{ recipe.effectiveName || recipe.name || 'Unknown recipe' }}</strong>
        <p>
          Learned skill: {{ recipe.effectiveLearnedSkill ?? 'Unknown' }} · Output:
          {{ recipe.effectiveOutputQuantity ?? 'Unknown' }}
          {{ recipe.effectiveOutputItemName ?? 'Unknown item' }}
        </p>
        @if (recipe.effectiveFields['name']?.precedence === 'UNKNOWN' && recipe.name) {
          <small
            >Source recipe name is retained as evidence but is not selected as effective.</small
          >
        }
        <small>{{ recipe.verificationStatus }} · {{ recipe.provenance }}</small>
        @for (field of recipeFieldEntries(recipe.effectiveFields); track field.name) {
          @if (field.value.effectiveValue !== null && field.value.effectiveValue !== undefined) {
            <app-source-attribution [sources]="sourceNames(field.value)" />
          }
        }
        <button (click)="showMaterials(recipe.id)">Show materials</button>
        @if (selectedRecipe() === recipe.id) {
          @for (material of materials(); track material.itemId) {
            <div>
              {{ material.effectiveQuantity ?? 'Unknown' }} × {{ material.name }}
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
        <small>{{ reference.verificationStatus }} · {{ reference.provenance }}</small>
        @for (field of referenceFieldEntries(reference.fields); track field.name) {
          <app-source-attribution [sources]="sourceNames(field.value)" />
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
  readonly recipes = signal<
    Array<{
      id: string;
      name: string;
      learnedSkill: number | null;
      outputQuantity: number | null;
      outputItemName: string | null;
      verificationStatus: string;
      provenance: string;
      effectiveName: string | null;
      effectiveLearnedSkill: number | null;
      effectiveOutputQuantity: number | null;
      effectiveOutputItemName: string | null;
      effectiveFields: Record<string, EffectiveReferenceField>;
    }>
  >([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly materials = signal<
    Array<{
      itemId: number;
      name: string;
      quantity: number;
      effectiveQuantity: number | null;
      effectiveFields: Record<string, EffectiveReferenceField>;
    }>
  >([]);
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
      verificationStatus: string;
      provenance: string;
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
    return field.sources.some((source) => source.provider?.toUpperCase() === 'FOREVERDB')
      ? ['foreverdb']
      : [];
  }
}
