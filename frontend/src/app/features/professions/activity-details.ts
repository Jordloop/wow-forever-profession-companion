import { Component, input } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import type {
  Character,
  EffectiveReferenceField,
  ProfessionRecipe,
  ProfessionReference,
  RecipeMaterial,
} from '../../core/api.service';
import { formatCount, formatDateTime, formatMissing } from '../../shared/formatting';
import {
  SourceAttribution,
  sourceAttribution,
  sourceAttributionForSources,
} from '../../shared/source-attribution';

export function referenceName(reference: ProfessionReference): string {
  return reference.displayName || reference.sourceDisplayName || reference.subjectKey || '--';
}

export function eligibility(reference: ProfessionReference): string {
  return !reference.eligibilityStatus || reference.eligibilityStatus === 'UNKNOWN'
    ? '--'
    : reference.eligibilityStatus;
}

export function recipeOutput(recipe: ProfessionRecipe): string {
  let quantity = formatCount(recipe.outputQuantity);
  if (
    recipe.outputQuantity == null &&
    recipe.outputQuantityMin != null &&
    recipe.outputQuantityMax != null
  ) {
    quantity = `${formatCount(recipe.outputQuantityMin)}–${formatCount(recipe.outputQuantityMax)}`;
  }
  return `${quantity} ${formatMissing(recipe.outputItemName)}`;
}

export function fieldSources(field: EffectiveReferenceField) {
  return sourceAttributionForSources([
    ...field.sources,
    { provider: field.sourceProvider, provenance: field.provenance },
  ]);
}

export function providerSources(field: EffectiveReferenceField) {
  const sources = field.sources.flatMap((source) => source.sources ?? []);
  return [...new Map(sources.map((source) => [`${source.key}|${source.url}`, source])).values()];
}

@Component({
  selector: 'app-activity-details',
  imports: [NgTemplateOutlet, SourceAttribution],
  template: `
    @if (recipe(); as item) {
      <h2>{{ formatMissing(item.name) }}</h2>
      <p>Required skill: {{ count(item.learnedSkill) }} · Output: {{ output(item) }}</p>
      @if (item.trainingRequirements?.length) {
        <p>Training: {{ item.trainingRequirements?.join(', ') }}</p>
      }
      <h3>Materials</h3>
      @if (materialsLoading()) {
        <p role="status">Loading materials…</p>
      } @else if (materialsError()) {
        <p role="alert">{{ materialsError() }}</p>
      } @else if (materials().length === 0) {
        <p>No material reference is available.</p>
      } @else {
        <div class="scroll">
          <table>
            <thead>
              <tr>
                <th>Material</th>
                <th>Required</th>
                <th>Owned</th>
                <th>Needed</th>
              </tr>
            </thead>
            <tbody>
              @for (material of materials(); track material.itemId) {
                <tr>
                  <th scope="row">{{ formatMissing(material.name) }}</th>
                  <td>{{ count(material.quantity) }}</td>
                  <td>{{ count(owned(material.itemId)) }}</td>
                  <td>
                    <span [class]="neededClass(material)">{{ count(needed(material)) }}</span>
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
      <details>
        <summary>Data details</summary>
        <app-source-attribution
          [sources]="attribution(item.sourceProvider, item.provenance)"
          [providerSources]="item.sources ?? []"
        />
        <app-source-attribution [sources]="attribution(item.outputItemSourceProvider)" />
        <p>
          Classification: {{ formatMissing(item.sourceClassification) }} · Skill thresholds:
          {{ count(item.skillOrange) }} / {{ count(item.skillYellow) }} /
          {{ count(item.skillGreen) }} / {{ count(item.skillGrey) }}
        </p>
        <p>
          Output item observed:
          <time
            [attr.datetime]="item.outputItemSourceObservedAt"
            [title]="item.outputItemSourceObservedAt"
            >{{ dateTime(item.outputItemSourceObservedAt) }}</time
          >
          · Retrieved:
          <time [attr.datetime]="item.outputItemRetrievedAt" [title]="item.outputItemRetrievedAt">{{
            dateTime(item.outputItemRetrievedAt)
          }}</time>
        </p>
        <ng-container *ngTemplateOutlet="fields; context: { $implicit: item.effectiveFields }" />
        @for (material of materials(); track material.itemId) {
          <h3>{{ material.name }}</h3>
          <app-source-attribution
            [sources]="attribution(material.itemSourceProvider, material.provenance)"
            [providerSources]="material.sources ?? []"
          />
          <p>
            Item observed:
            <time
              [attr.datetime]="material.itemSourceObservedAt"
              [title]="material.itemSourceObservedAt"
              >{{ dateTime(material.itemSourceObservedAt) }}</time
            >
            · Retrieved:
            <time [attr.datetime]="material.itemRetrievedAt" [title]="material.itemRetrievedAt">{{
              dateTime(material.itemRetrievedAt)
            }}</time>
          </p>
          <ng-container
            *ngTemplateOutlet="fields; context: { $implicit: material.effectiveFields }"
          />
        }
      </details>
    } @else if (reference(); as item) {
      <h2>{{ referenceName(item) }}</h2>
      <p>Minimum skill: {{ count(item.minimumSkill) }} · Eligibility: {{ eligibility(item) }}</p>
      <details>
        <summary>Data details</summary>
        @if (!item.displayName && item.sourceDisplayName) {
          <p>Source label is evidence only; no eligible effective label is available.</p>
        }
        <app-source-attribution [sources]="attribution(item.itemSourceProvider, item.provenance)" />
        <ng-container *ngTemplateOutlet="fields; context: { $implicit: item.fields }" />
      </details>
    } @else {
      <h2>Selected activity</h2>
      <p>Select a recipe or resource to view details.</p>
    }

    <ng-template #fields let-values>
      @for (field of entries(values); track field.name) {
        <div class="field">
          <strong>{{ field.name }}</strong>: {{ formatMissing(field.value.effectiveValue) }} ·
          {{ field.value.precedence }} · {{ field.value.verificationStatus }}
          @if (field.value.sourceValue != null) {
            <div>Source: {{ formatMissing(field.value.sourceValue) }}</div>
          }
          <div>
            Source provider: {{ formatMissing(field.value.sourceProvider) }} · Provenance:
            {{ formatMissing(field.value.provenance) }} · Observed:
            {{ dateTime(field.value.sourceObservedAt) }} · Retrieved:
            {{ dateTime(field.value.retrievedAt) }}
          </div>
          <app-source-attribution
            [sources]="fieldSources(field.value)"
            [providerSources]="providerSources(field.value)"
          />
          @for (assertion of field.value.assertions; track $index) {
            <div>
              Correction: {{ formatMissing(assertion.value) }} ·
              {{ formatMissing(assertion.verificationStatus) }} ·
              {{ formatMissing(assertion.evidenceKind) }} ·
              {{ formatMissing(assertion.provenance) }} · Confirmed:
              {{ dateTime(assertion.confirmedAt) }}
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
    </ng-template>
  `,
  styles: [
    `
      h2 {
        margin: 0 0 6px;
      }
      h3 {
        margin: 8px 0 4px;
        font-size: 13px;
      }
      p {
        margin: 5px 0;
      }
      .scroll {
        max-height: min(38vh, 340px);
        overflow: auto;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        font-size: 12px;
      }
      th,
      td {
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
      }
      thead th {
        position: sticky;
        top: 0;
        background: var(--surface);
      }
      tbody th {
        font-weight: normal;
      }
      th:not(:first-child),
      td:not(:first-child) {
        text-align: right;
      }
      .sufficient {
        color: #8fb89a;
      }
      .shortage {
        color: #cc8b85;
      }
      .unknown {
        color: #929292;
      }
      summary {
        cursor: pointer;
        margin-top: 8px;
      }
      .field {
        border-top: 1px solid var(--border);
        padding: 5px 0;
        font-size: 12px;
      }
    `,
  ],
})
export class ActivityDetails {
  readonly recipe = input<ProfessionRecipe | null>(null);
  readonly reference = input<ProfessionReference | null>(null);
  readonly materials = input<RecipeMaterial[]>([]);
  readonly character = input<Character | null>(null);
  readonly materialsLoading = input(false);
  readonly materialsError = input<string | null>(null);
  readonly count = formatCount;
  readonly formatMissing = formatMissing;
  readonly dateTime = formatDateTime;
  readonly attribution = sourceAttribution;
  readonly output = recipeOutput;
  readonly referenceName = referenceName;
  readonly eligibility = eligibility;
  readonly fieldSources = fieldSources;
  readonly providerSources = providerSources;

  owned(itemId: number): number | null {
    return this.character()?.inventory?.find((item) => item.itemId === itemId)?.quantity ?? null;
  }

  needed(material: RecipeMaterial): number | null {
    const owned = this.owned(material.itemId);
    return material.quantity == null || owned == null
      ? null
      : Math.max(0, material.quantity - owned);
  }

  neededClass(material: RecipeMaterial): string {
    const needed = this.needed(material);
    return needed == null ? 'unknown' : needed === 0 ? 'sufficient' : 'shortage';
  }

  entries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }
}
