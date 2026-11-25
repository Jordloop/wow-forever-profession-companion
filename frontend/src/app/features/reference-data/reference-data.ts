import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { forkJoin, type Observable } from 'rxjs';
import {
  ApiService,
  type EffectiveReferenceField,
  type ProfessionRecipe,
  type ProfessionReference,
  type RecipeMaterial,
  type ReferenceCorrection,
} from '../../core/api.service';
import { workspaces } from '../../core/workspaces';
import {
  SourceAttribution,
  sourceAttribution,
  sourceAttributionForSources,
  type DataSource,
} from '../../shared/source-attribution';

type GatheringAssertion = {
  id: number;
  profession: string;
  subjectKey: number;
  displayName: string;
  minimumSkill: number | null;
  eligibilityStatus: string;
  verificationStatus: string;
  evidenceKind: string;
  evidenceUrl: string | null;
  evidenceNote: string | null;
  confirmedAt: string | null;
  provenance: string;
};

@Component({
  selector: 'app-reference-data-page',
  imports: [CommonModule, FormsModule, SourceAttribution],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p>
      Review source reference values, manage manual corrections, and record gathering observations.
    </p>

    @if (!loaded() && loading()) {
      <section class="panel" role="status">Loading reference data…</section>
    }
    @if (error()) {
      <section class="panel error" role="alert">{{ error() }}</section>
    }
    @if (loading() && loaded()) {
      <section class="panel" role="status">Refreshing reference data…</section>
    }
    @if (notice()) {
      <section class="panel notice" role="status">{{ notice() }}</section>
    }

    <section class="panel">
      <h2>
        {{
          reviewingCorrectionId()
            ? 'Resolve manual correction review'
            : editingCorrectionId()
              ? 'Update manual correction'
              : 'Add manual correction'
        }}
      </h2>
      <p>
        Corrections are UNVERIFIED by default. User confirmation records your attestation; it is not
        independent or provider verification.
      </p>
      @if (reviewingCorrectionId()) {
        <p>Resolving preserved legacy review item #{{ reviewingCorrectionId() }}.</p>
      }
      <div class="form-grid">
        <label
          >Profession
          <select
            [(ngModel)]="profession"
            (ngModelChange)="onProfessionChange($event)"
            [disabled]="saving() || !!editingCorrectionId()"
          >
            <option value="">Choose profession…</option>
            <option value="Mining">Mining</option>
            <option value="Herbalism">Herbalism</option>
          </select>
        </label>
        <label
          >Subject
          <select
            [(ngModel)]="subjectType"
            (ngModelChange)="onSubjectTypeChange()"
            [disabled]="saving() || !!editingCorrectionId()"
          >
            <option value="">Choose subject type…</option>
            <option value="training">Training</option>
            <option value="recipe">Recipe</option>
            <option value="recipe_material">Recipe material</option>
            <option value="gathering">Gathering item</option>
          </select>
        </label>
        @if (subjectType === 'recipe_material') {
          <label
            >Canonical recipe ID
            <input
              [(ngModel)]="recipeContextId"
              autocomplete="off"
              [disabled]="saving() || !!editingCorrectionId()"
            />
          </label>
        }
        <label
          >{{ subjectKeyLabel() }}
          <input
            [(ngModel)]="subjectKey"
            autocomplete="off"
            [disabled]="saving() || !!editingCorrectionId()"
          />
        </label>
        <label
          >Field
          <select [(ngModel)]="fieldName" [disabled]="saving() || !!editingCorrectionId()">
            @for (field of supportedFields(); track field.value) {
              <option [value]="field.value">{{ field.label }}</option>
            }
          </select>
        </label>
        <label
          >Corrected value
          @if (fieldName === 'eligibilityStatus') {
            <select [(ngModel)]="correctedValue" [disabled]="saving()">
              <option value="UNKNOWN">UNKNOWN</option>
              <option value="ELIGIBLE">ELIGIBLE</option>
              <option value="INELIGIBLE">INELIGIBLE</option>
            </select>
          } @else {
            <input
              [(ngModel)]="correctedValue"
              [disabled]="saving()"
              [attr.inputmode]="
                fieldName === 'name' || fieldName === 'displayName' ? null : 'numeric'
              "
            />
          }
        </label>
        <label
          >Evidence type
          <select [(ngModel)]="evidenceKind" [disabled]="saving()">
            <option value="">No evidence recorded</option>
            <option value="IN_GAME_OBSERVATION">In-game observation</option>
            <option value="EXTERNAL_REFERENCE">External reference</option>
            <option value="MANUAL_NOTE">Manual note</option>
          </select>
        </label>
        @if (evidenceKind === 'EXTERNAL_REFERENCE') {
          <label
            >Evidence URL
            <input [(ngModel)]="evidenceUrl" type="url" autocomplete="url" [disabled]="saving()" />
          </label>
        }
        @if (evidenceKind === 'IN_GAME_OBSERVATION' || evidenceKind === 'MANUAL_NOTE') {
          <label
            >Evidence note
            <textarea [(ngModel)]="evidenceNote" [disabled]="saving()"></textarea>
          </label>
        }
      </div>
      <div class="actions">
        <button (click)="saveCorrection()" [disabled]="saving()">Save correction</button>
        @if (editingCorrectionId() || reviewingCorrectionId()) {
          <button class="secondary" (click)="resetCorrectionForm()" [disabled]="saving()">
            {{ reviewingCorrectionId() ? 'Cancel review' : 'Cancel edit' }}
          </button>
        }
      </div>
    </section>

    <section class="panel">
      <h2>Manual gathering reference</h2>
      <p>
        Record only an existing canonical catalog item and the generic GATHERING activity.
        Eligibility defaults to UNKNOWN; no gathering rates or unsupported activity types are
        inferred.
      </p>
      <div class="form-grid">
        <label
          >Profession
          <select
            [(ngModel)]="assertionProfession"
            (ngModelChange)="onProfessionChange($event)"
            [disabled]="saving()"
          >
            <option value="Mining">Mining</option>
            <option value="Herbalism">Herbalism</option>
          </select>
        </label>
        <label
          >Canonical item ID
          <input [(ngModel)]="assertionItemId" inputmode="numeric" [disabled]="saving()" />
        </label>
        <label
          >Minimum skill (optional)
          <input [(ngModel)]="assertionMinimumSkill" inputmode="numeric" [disabled]="saving()" />
        </label>
        <label
          >Eligibility
          <select [(ngModel)]="assertionEligibility" [disabled]="saving()">
            <option value="UNKNOWN">UNKNOWN</option>
            <option value="ELIGIBLE">ELIGIBLE</option>
            <option value="INELIGIBLE">INELIGIBLE</option>
          </select>
        </label>
        <label
          >Evidence type
          <select [(ngModel)]="assertionEvidenceKind" [disabled]="saving()">
            <option value="">No evidence recorded</option>
            <option value="IN_GAME_OBSERVATION">In-game observation</option>
            <option value="EXTERNAL_REFERENCE">External reference</option>
            <option value="MANUAL_NOTE">Manual note</option>
          </select>
        </label>
        @if (assertionEvidenceKind === 'EXTERNAL_REFERENCE') {
          <label
            >Evidence URL
            <input
              [(ngModel)]="assertionEvidenceUrl"
              type="url"
              autocomplete="url"
              [disabled]="saving()"
            />
          </label>
        }
        @if (
          assertionEvidenceKind === 'IN_GAME_OBSERVATION' || assertionEvidenceKind === 'MANUAL_NOTE'
        ) {
          <label
            >Evidence note
            <textarea [(ngModel)]="assertionEvidenceNote" [disabled]="saving()"></textarea>
          </label>
        }
      </div>
      <button (click)="saveAssertion()" [disabled]="saving()">Save gathering reference</button>
    </section>

    <h2>Effective reference values</h2>
    @if (loaded() && !error() && referenceRows().length === 0) {
      <section class="panel">
        <p>No provider or manual reference data is currently available.</p>
      </section>
    }
    @for (
      reference of referenceRows();
      track reference.profession +
        reference.subjectType +
        reference.contextKey +
        reference.subjectKey
    ) {
      <section class="panel">
        <strong>{{
          reference.displayName || reference.sourceDisplayName || reference.subjectKey
        }}</strong>
        <small
          >{{ reference.profession }} · {{ reference.subjectType }} ·
          {{ reference.subjectKey }}</small
        >
        @if (!reference.displayName && reference.sourceDisplayName) {
          <p>Source label is retained as evidence and is not selected as an effective value.</p>
        }
        <p>
          Minimum skill: {{ reference.minimumSkill ?? 'Unknown' }} · Rank cap:
          {{ reference.rankCap ?? 'Unknown' }} · Gathering eligibility:
          {{ reference.eligibilityStatus }}
        </p>
        @for (field of fieldEntries(reference.fields); track field.name) {
          <div class="field-detail">
            <strong>{{ field.name }}:</strong>
            Effective {{ displayValue(field.value.effectiveValue) }}
            <span>({{ field.value.precedence }} · {{ field.value.verificationStatus }})</span>
            @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
              <div>Underlying source: {{ displayValue(field.value.sourceValue) }}</div>
            }
            @for (source of field.value.sources; track sourceKey(source)) {
              <div class="source-observation">
                Source observation: {{ displayValue(source.value) }} ·
                {{ source.provider || 'Unknown provider' }} ·
                {{ source.eligible ? 'Eligible' : 'Not eligible' }}
                · Observed {{ source.sourceObservedAt || 'unknown' }} · Retrieved
                {{ source.retrievedAt || 'unknown' }}
                @if (source.provenance) {
                  · {{ source.provenance }}
                }
                <app-source-attribution [sources]="attributionForSources([source])" />
              </div>
            }
            @for (assertion of field.value.assertions; track assertionKey(assertion)) {
              <div class="source-observation">
                Manual assertion: {{ displayValue(assertion.value) }} ·
                {{ assertion.verificationStatus }} · {{ assertion.evidenceKind || 'No evidence' }} ·
                Confirmed {{ assertion.confirmedAt || 'not confirmed' }}
                @if (assertion.provenance) {
                  · {{ assertion.provenance }}
                }
                @if (assertion.evidenceUrl) {
                  ·
                  <a [href]="assertion.evidenceUrl" target="_blank" rel="noopener noreferrer"
                    >Open evidence</a
                  >
                }
                @if (assertion.evidenceNote) {
                  · {{ assertion.evidenceNote }}
                }
                <app-source-attribution [sources]="evidenceSources(assertion.evidenceUrl)" />
              </div>
            }
            @if (field.value.correctionEvidenceUrl) {
              <a
                [href]="field.value.correctionEvidenceUrl"
                target="_blank"
                rel="noopener noreferrer"
              >
                Open correction evidence
              </a>
              <app-source-attribution
                [sources]="evidenceSources(field.value.correctionEvidenceUrl)"
              />
            }
            @if (field.value.correctionEvidenceNote) {
              <div>{{ field.value.correctionEvidenceNote }}</div>
            }
            @if (canCorrect(reference, field.name)) {
              <button
                class="secondary"
                (click)="beginCorrection(reference, field.name)"
                [disabled]="saving()"
              >
                Correct this field
              </button>
            }
          </div>
        }
      </section>
    }

    <h2>Recipe and material references</h2>
    @if (loaded() && !error() && recipes().length === 0) {
      <section class="panel"><p>No recipe reference data is currently available.</p></section>
    }
    @for (recipe of recipes(); track recipe.id) {
      <section class="panel">
        <strong>{{ recipe.name || 'Unknown recipe name' }}</strong>
        <small>{{ recipe.profession }} · Recipe {{ recipe.id }}</small>
        @if (recipe.outputItemName) {
          <div>
            Output item: {{ recipe.outputItemName }}
            <app-source-attribution
              [sources]="attributionForProvider(recipe.outputItemSourceProvider)"
            />
          </div>
          <small>
            Item source {{ recipe.outputItemSourceProvider || 'unknown' }} · Observed
            {{ recipe.outputItemSourceObservedAt || 'unknown' }} · Retrieved
            {{ recipe.outputItemRetrievedAt || 'unknown' }}
          </small>
        }
        @for (field of fieldEntries(recipe.effectiveFields); track field.name) {
          <div class="field-detail">
            <strong>{{ field.name }}:</strong>
            Effective {{ displayValue(field.value.effectiveValue) }}
            <span>({{ field.value.precedence }} · {{ field.value.verificationStatus }})</span>
            @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
              <div>Underlying source: {{ displayValue(field.value.sourceValue) }}</div>
            }
            @for (source of field.value.sources; track sourceKey(source)) {
              <div class="source-observation">
                Source observation: {{ displayValue(source.value) }} ·
                {{ source.provider || 'Unknown provider' }} ·
                {{ source.eligible ? 'Eligible' : 'Not eligible' }}
                · Observed {{ source.sourceObservedAt || 'unknown' }} · Retrieved
                {{ source.retrievedAt || 'unknown' }}
                @if (source.provenance) {
                  · {{ source.provenance }}
                }
                <app-source-attribution [sources]="attributionForSources([source])" />
              </div>
            }
            @if (field.value.correctionEvidenceUrl) {
              <a
                [href]="field.value.correctionEvidenceUrl"
                target="_blank"
                rel="noopener noreferrer"
                >Open correction evidence</a
              >
              <app-source-attribution
                [sources]="evidenceSources(field.value.correctionEvidenceUrl)"
              />
            }
            @if (field.value.correctionEvidenceNote) {
              <div>{{ field.value.correctionEvidenceNote }}</div>
            }
            @if (canCorrect(recipe, field.name)) {
              <button
                class="secondary"
                (click)="beginRecipeCorrection(recipe, field.name)"
                [disabled]="saving()"
              >
                Correct this field
              </button>
            }
          </div>
        }
        <button
          class="secondary"
          (click)="selectRecipe(recipe)"
          [disabled]="saving() || loadingMaterials()"
        >
          {{
            selectedRecipeId() === recipe.id ? 'Selected for material review' : 'Review materials'
          }}
        </button>
      </section>
    }
    @if (loadingMaterials()) {
      <section class="panel" role="status">Loading recipe materials…</section>
    }
    @if (
      selectedRecipeId() &&
      materialsForRecipeId() === selectedRecipeId() &&
      !loadingMaterials() &&
      materials().length === 0
    ) {
      <section class="panel"><p>No material references are recorded for this recipe.</p></section>
    }
    @if (materialsForRecipeId() === selectedRecipeId()) {
      @for (material of materials(); track material.recipeId + ':' + material.itemId) {
        <section class="panel">
          <strong>{{ material.name }} ({{ material.itemId }})</strong>
          <small>Recipe {{ material.recipeId }} · {{ material.profession }}</small>
          <app-source-attribution [sources]="attributionForProvider(material.itemSourceProvider)" />
          <small>
            Item source {{ material.itemSourceProvider || 'unknown' }} · Observed
            {{ material.itemSourceObservedAt || 'unknown' }} · Retrieved
            {{ material.itemRetrievedAt || 'unknown' }}
          </small>
          @for (field of fieldEntries(material.effectiveFields); track field.name) {
            <div class="field-detail">
              <strong>{{ field.name }}:</strong>
              Effective {{ displayValue(field.value.effectiveValue) }}
              <span>({{ field.value.precedence }} · {{ field.value.verificationStatus }})</span>
              @if (field.value.sourceValue !== null && field.value.sourceValue !== undefined) {
                <div>Underlying source: {{ displayValue(field.value.sourceValue) }}</div>
              }
              @for (source of field.value.sources; track sourceKey(source)) {
                <div class="source-observation">
                  Source observation: {{ displayValue(source.value) }} ·
                  {{ source.provider || 'Unknown provider' }} ·
                  {{ source.eligible ? 'Eligible' : 'Not eligible' }}
                  · Observed {{ source.sourceObservedAt || 'unknown' }} · Retrieved
                  {{ source.retrievedAt || 'unknown' }}
                  @if (source.provenance) {
                    · {{ source.provenance }}
                  }
                  <app-source-attribution [sources]="attributionForSources([source])" />
                </div>
              }
              @if (field.value.correctionEvidenceUrl) {
                <a
                  [href]="field.value.correctionEvidenceUrl"
                  target="_blank"
                  rel="noopener noreferrer"
                  >Open correction evidence</a
                >
                <app-source-attribution
                  [sources]="evidenceSources(field.value.correctionEvidenceUrl)"
                />
              }
              @if (field.value.correctionEvidenceNote) {
                <div>{{ field.value.correctionEvidenceNote }}</div>
              }
              @if (canCorrect(material, field.name)) {
                <button
                  class="secondary"
                  (click)="beginMaterialCorrection(material, field.name)"
                  [disabled]="saving()"
                >
                  Correct this field
                </button>
              }
            </div>
          }
        </section>
      }
    }

    <h2>Manual corrections and review items</h2>
    @if (loaded() && !error() && corrections().length === 0) {
      <section class="panel"><p>No manual corrections or legacy review items.</p></section>
    }
    @for (correction of corrections(); track correction.id) {
      <section class="panel">
        <strong>
          {{ correction.profession || 'Profession unresolved' }} · {{ correction.subjectType }} ·
          {{ correction.subjectKey }} · {{ correction.fieldName }}
        </strong>
        <p>Value: {{ correction.correctedValue ?? 'Invalid or missing legacy value' }}</p>
        <small
          >{{ correction.state }} · {{ correction.precedence }} ·
          {{ correction.verificationStatus }} · Evidence:
          {{ correction.evidenceKind || 'none recorded' }}</small
        >
        @if (correction.resolutionIssue) {
          <p role="alert">{{ correction.resolutionIssue }}</p>
        }
        @if (correction.verificationStatus === 'USER_CONFIRMED') {
          <p>User-confirmed; not independently or provider verified.</p>
        }
        @if (correction.evidenceUrl) {
          <a [href]="correction.evidenceUrl" target="_blank" rel="noopener noreferrer"
            >Open evidence</a
          >
          <app-source-attribution [sources]="evidenceSources(correction.evidenceUrl)" />
        }
        @if (correction.evidenceNote) {
          <p>{{ correction.evidenceNote }}</p>
        }
        <div class="actions">
          @if (correction.state === 'ACTIVE') {
            <button class="secondary" (click)="editCorrection(correction)" [disabled]="saving()">
              Edit
            </button>
            @if (correction.verificationStatus === 'UNVERIFIED') {
              <button
                class="secondary"
                (click)="confirmCorrection(correction)"
                [disabled]="saving()"
              >
                Confirm as user
              </button>
            }
          } @else {
            <button class="secondary" (click)="reviewCorrection(correction)" [disabled]="saving()">
              Resolve review item
            </button>
          }
          <button class="danger" (click)="removeCorrection(correction)" [disabled]="saving()">
            Remove
          </button>
        </div>
      </section>
    }

    <h2>Gathering assertions</h2>
    @if (loaded() && !error() && assertions().length === 0) {
      <section class="panel"><p>No manual gathering assertions are recorded.</p></section>
    }
    @for (assertion of assertions(); track assertion.id) {
      <section class="panel">
        <strong
          >{{ assertion.profession }} · {{ assertion.displayName }} ({{
            assertion.subjectKey
          }})</strong
        >
        <p>
          Eligibility: {{ assertion.eligibilityStatus }} · Minimum skill:
          {{ assertion.minimumSkill ?? 'Unknown' }}
        </p>
        <small>{{ assertion.verificationStatus }} · Gap-filling reference</small>
        <small>
          Evidence: {{ assertion.evidenceKind || 'none recorded' }} · Confirmed:
          {{ assertion.confirmedAt || 'not confirmed' }} · {{ assertion.provenance }}
        </small>
        @if (assertion.verificationStatus === 'USER_CONFIRMED') {
          <p>User-confirmed; not independently or provider verified.</p>
        }
        @if (assertion.evidenceUrl) {
          <a [href]="assertion.evidenceUrl" target="_blank" rel="noopener noreferrer"
            >Open evidence</a
          >
        }
        @if (assertion.evidenceNote) {
          <p>{{ assertion.evidenceNote }}</p>
        }
        <app-source-attribution [sources]="assertionSources(assertion)" />
        <div class="actions">
          <button
            class="secondary"
            (click)="beginAssertionCorrection(assertion, 'eligibilityStatus')"
            [disabled]="saving()"
          >
            Correct eligibility
          </button>
          @if (assertion.verificationStatus === 'UNVERIFIED') {
            <button class="secondary" (click)="confirmAssertion(assertion)" [disabled]="saving()">
              Confirm as user
            </button>
          }
          <button class="danger" (click)="removeAssertion(assertion)" [disabled]="saving()">
            Remove
          </button>
        </div>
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
      .form-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
        gap: 12px;
      }
      label {
        display: grid;
        gap: 4px;
      }
      input,
      select,
      textarea {
        background: var(--surface);
        color: var(--text);
        border: 1px solid var(--border);
        border-radius: 4px;
        padding: 7px;
      }
      textarea {
        min-height: 70px;
      }
      .actions {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin-top: 10px;
      }
      .field-detail {
        border-top: 1px solid var(--border);
        padding: 8px 0;
      }
      .source-observation {
        margin: 6px 0;
        padding-left: 8px;
        border-left: 2px solid var(--border);
      }
      .field-detail span,
      small {
        color: var(--muted);
        display: block;
      }
      .error,
      .danger {
        color: var(--danger, #f88);
      }
      .notice {
        color: var(--success, #8d8);
      }
      .secondary {
        background: transparent;
        color: var(--text);
        border: 1px solid var(--border);
      }
    `,
  ],
})
export class ReferenceDataPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'reference-data')!;
  private readonly api = inject(ApiService);
  readonly attributionForProvider = sourceAttribution;
  readonly attributionForSources = sourceAttributionForSources;
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly referenceRows = signal<ProfessionReference[]>([]);
  readonly corrections = signal<ReferenceCorrection[]>([]);
  readonly assertions = signal<GatheringAssertion[]>([]);
  readonly recipes = signal<ProfessionRecipe[]>([]);
  readonly materials = signal<RecipeMaterial[]>([]);
  readonly selectedRecipeId = signal<string | null>(null);
  readonly materialsForRecipeId = signal<string | null>(null);
  readonly loadingMaterials = signal(false);
  private loadRequest = 0;
  private materialsRequest = 0;
  private mutationRequest = 0;

  profession = 'Mining';
  subjectType = 'training';
  contextKey = '';
  recipeContextId = '';
  subjectKey = '';
  fieldName = 'displayName';
  correctedValue = '';
  evidenceKind = '';
  evidenceUrl = '';
  evidenceNote = '';
  assertionProfession = 'Mining';
  assertionItemId = '';
  assertionMinimumSkill = '';
  assertionEligibility = 'UNKNOWN';
  assertionEvidenceKind = '';
  assertionEvidenceUrl = '';
  assertionEvidenceNote = '';
  readonly editingCorrectionId = signal<number | null>(null);
  readonly reviewingCorrectionId = signal<number | null>(null);

  constructor() {
    this.load();
  }

  supportedFields() {
    return this.fieldOptionsFor(this.subjectType);
  }

  subjectKeyLabel() {
    return this.subjectType === 'gathering' || this.subjectType === 'recipe_material'
      ? 'Canonical item ID'
      : this.subjectType === 'recipe'
        ? 'Canonical recipe ID'
        : 'Training reference key';
  }

  onSubjectTypeChange() {
    this.contextKey = this.subjectType === 'gathering' ? 'activity:GATHERING' : '';
    this.fieldName = this.supportedFields()[0]?.value ?? '';
    if (this.subjectType === 'recipe_material') this.recipeContextId = '';
  }

  load() {
    const request = ++this.loadRequest;
    const profession = this.profession;
    const hadLoaded = this.loaded();
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      reference: this.api.professionReference(profession),
      corrections: this.api.corrections(),
      assertions: this.api.gatheringAssertions(profession),
      recipes: this.api.recipes(profession),
    }).subscribe({
      next: (value) => {
        if (request !== this.loadRequest || profession !== this.profession) return;
        this.referenceRows.set(value.reference);
        this.corrections.set(value.corrections);
        this.assertions.set(value.assertions);
        this.recipes.set(value.recipes);
        this.loaded.set(true);
        this.loading.set(false);
      },
      error: () => {
        if (request !== this.loadRequest || profession !== this.profession) return;
        this.loading.set(false);
        this.error.set(
          hadLoaded
            ? 'Refresh failed. Showing the last successfully loaded reference data.'
            : 'Reference data could not be loaded. Try again.',
        );
      },
    });
  }

  onProfessionChange(profession: string) {
    this.mutationRequest += 1;
    this.saving.set(false);
    this.profession = profession;
    this.assertionProfession = profession;
    this.referenceRows.set([]);
    this.corrections.set([]);
    this.assertions.set([]);
    this.recipes.set([]);
    this.selectedRecipeId.set(null);
    this.materialsForRecipeId.set(null);
    this.materials.set([]);
    this.loadingMaterials.set(false);
    this.materialsRequest += 1;
    this.loaded.set(false);
    this.load();
  }

  saveCorrection() {
    const contextKey =
      this.subjectType === 'recipe_material'
        ? this.recipeMaterialContext(this.recipeContextId)
        : this.subjectType === 'gathering'
          ? 'activity:GATHERING'
          : '';
    const request = {
      profession: this.profession,
      subjectType: this.subjectType,
      contextKey,
      subjectKey: this.subjectKey.trim(),
      fieldName: this.fieldName,
      correctedValue: this.correctedValue,
      evidenceKind: this.evidenceKind || null,
      evidenceUrl: this.evidenceUrl.trim(),
      evidenceNote: this.evidenceNote.trim(),
    };
    if (
      !request.profession ||
      !this.supportedSubjectTypes().includes(request.subjectType) ||
      !request.subjectKey ||
      (request.subjectType === 'recipe_material' && !this.recipeContextId.trim()) ||
      !request.fieldName ||
      !request.correctedValue.trim()
    ) {
      this.error.set(
        'Choose a profession, subject, complete identity, field and non-blank corrected value.',
      );
      return;
    }
    this.saveWith(
      this.reviewingCorrectionId()
        ? this.api.resolveCorrection(this.reviewingCorrectionId()!, request)
        : this.editingCorrectionId()
          ? this.api.updateCorrection(this.editingCorrectionId()!, request)
          : this.api.saveCorrection(request),
      this.reviewingCorrectionId()
        ? 'Legacy correction resolved.'
        : 'Correction saved as unverified.',
      () => this.resetCorrectionForm(),
    );
  }

  saveAssertion() {
    const canonicalItemId = Number(this.assertionItemId);
    const minimumSkill = this.assertionMinimumSkill.trim()
      ? Number(this.assertionMinimumSkill)
      : null;
    if (
      !Number.isSafeInteger(canonicalItemId) ||
      canonicalItemId <= 0 ||
      (minimumSkill !== null && (!Number.isInteger(minimumSkill) || minimumSkill < 0))
    ) {
      this.error.set(
        'Enter an existing canonical item ID and a non-negative minimum skill or leave it blank.',
      );
      return;
    }
    this.saveWith(
      this.api.saveGatheringAssertion({
        profession: this.assertionProfession,
        canonicalItemId,
        minimumSkill,
        eligibilityStatus: this.assertionEligibility,
        evidenceKind: this.assertionEvidenceKind || null,
        evidenceUrl: this.assertionEvidenceUrl.trim(),
        evidenceNote: this.assertionEvidenceNote.trim(),
      }),
      'Gathering reference saved as unverified.',
      () => {
        this.assertionItemId = '';
        this.assertionMinimumSkill = '';
        this.assertionEligibility = 'UNKNOWN';
        this.assertionEvidenceKind = '';
        this.assertionEvidenceUrl = '';
        this.assertionEvidenceNote = '';
      },
    );
  }

  editCorrection(correction: ReferenceCorrection) {
    this.editingCorrectionId.set(correction.id);
    this.reviewingCorrectionId.set(null);
    this.profession = correction.profession ?? '';
    this.subjectType = correction.subjectType;
    this.contextKey = correction.contextKey;
    if (correction.subjectType === 'recipe_material') {
      this.recipeContextId = this.recipeIdFromContext(correction.contextKey);
    }
    this.subjectKey = correction.subjectKey;
    this.fieldName = correction.fieldName;
    if (!this.supportedFields().some((field) => field.value === this.fieldName)) {
      this.fieldName = this.supportedFields()[0]?.value ?? '';
    }
    this.correctedValue = correction.correctedValue ?? '';
    this.evidenceKind = correction.evidenceKind ?? '';
    this.evidenceUrl = correction.evidenceUrl ?? '';
    this.evidenceNote = correction.evidenceNote ?? '';
  }

  reviewCorrection(correction: ReferenceCorrection) {
    this.reviewingCorrectionId.set(correction.id);
    this.editingCorrectionId.set(null);
    this.profession = correction.profession ?? '';
    this.subjectType = this.supportedSubjectTypes().includes(correction.subjectType)
      ? correction.subjectType
      : '';
    this.contextKey = correction.contextKey;
    this.recipeContextId =
      correction.subjectType === 'recipe_material'
        ? this.recipeIdFromContext(correction.contextKey)
        : '';
    this.subjectKey = correction.subjectKey;
    this.fieldName = correction.fieldName;
    if (!this.supportedFields().some((field) => field.value === this.fieldName)) {
      this.fieldName = this.supportedFields()[0]?.value ?? '';
    }
    this.correctedValue = correction.correctedValue ?? '';
    this.evidenceKind = correction.evidenceKind ?? '';
    this.evidenceUrl = correction.evidenceUrl ?? '';
    this.evidenceNote = correction.evidenceNote ?? '';
  }

  confirmCorrection(correction: ReferenceCorrection) {
    this.saveWith(
      this.api.confirmCorrection(correction.id),
      'Correction marked USER_CONFIRMED by the user; this is not independent verification.',
    );
  }

  removeCorrection(correction: ReferenceCorrection) {
    this.saveWith(
      this.api.removeCorrection(correction.id),
      'Correction removed; source value is restored.',
    );
  }

  confirmAssertion(assertion: GatheringAssertion) {
    this.saveWith(
      this.api.confirmGatheringAssertion(assertion.id),
      'Assertion marked USER_CONFIRMED by the user; this is not independent verification.',
    );
  }

  removeAssertion(assertion: GatheringAssertion) {
    this.saveWith(
      this.api.removeGatheringAssertion(assertion.id),
      'Assertion removed. Any dependent correction remains preserved for review.',
    );
  }

  fieldEntries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }

  sourceKey(source: EffectiveReferenceField['sources'][number]) {
    return [
      source.provider,
      source.sourceObservedAt,
      source.retrievedAt,
      String(source.value),
      source.provenance,
    ].join('|');
  }

  assertionKey(assertion: EffectiveReferenceField['assertions'][number]) {
    return [
      assertion.evidenceKind,
      assertion.confirmedAt,
      assertion.value,
      assertion.evidenceUrl,
    ].join('|');
  }

  displayValue(value: unknown) {
    return value === null || value === undefined || value === '' ? 'Unknown' : String(value);
  }

  evidenceSources(url: string | null): readonly DataSource[] {
    if (!url) return [];
    try {
      const host = new URL(url).hostname.toLowerCase();
      return host === 'foreverdb.net' || host.endsWith('.foreverdb.net') ? ['foreverdb'] : [];
    } catch {
      return [];
    }
  }

  assertionSources(assertion: GatheringAssertion): readonly DataSource[] {
    return assertion.provenance.toUpperCase().includes('FOREVERDB')
      ? ['foreverdb']
      : this.evidenceSources(assertion.evidenceUrl);
  }

  beginAssertionCorrection(assertion: GatheringAssertion, fieldName: string) {
    this.editingCorrectionId.set(null);
    this.reviewingCorrectionId.set(null);
    this.profession = assertion.profession;
    this.subjectType = 'gathering';
    this.contextKey = 'activity:GATHERING';
    this.recipeContextId = '';
    this.subjectKey = String(assertion.subjectKey);
    this.fieldName = fieldName;
    this.correctedValue = '';
    this.evidenceKind = '';
    this.evidenceUrl = '';
    this.evidenceNote = '';
  }

  canCorrect(record: ProfessionReference | ProfessionRecipe | RecipeMaterial, fieldName: string) {
    if ('subjectType' in record) {
      return this.supportedFieldsFor(record.subjectType).includes(fieldName);
    }
    if ('outputQuantity' in record) {
      return ['name', 'learnedSkill', 'outputQuantity', 'outputItemId'].includes(fieldName);
    }
    return fieldName === 'quantity';
  }

  beginCorrection(reference: ProfessionReference, fieldName: string) {
    this.editingCorrectionId.set(null);
    this.reviewingCorrectionId.set(null);
    this.profession = reference.profession;
    this.subjectType = reference.subjectType;
    this.contextKey = reference.contextKey;
    this.recipeContextId =
      reference.subjectType === 'recipe_material'
        ? this.recipeIdFromContext(reference.contextKey)
        : '';
    this.subjectKey = reference.subjectKey;
    this.fieldName = fieldName;
    this.correctedValue = '';
    this.evidenceKind = '';
    this.evidenceUrl = '';
    this.evidenceNote = '';
  }

  beginRecipeCorrection(recipe: ProfessionRecipe, fieldName: string) {
    this.editingCorrectionId.set(null);
    this.reviewingCorrectionId.set(null);
    this.profession = recipe.profession;
    this.subjectType = 'recipe';
    this.contextKey = '';
    this.recipeContextId = '';
    this.subjectKey = recipe.id;
    this.fieldName = fieldName;
    this.correctedValue = '';
    this.evidenceKind = '';
    this.evidenceUrl = '';
    this.evidenceNote = '';
  }

  beginMaterialCorrection(material: RecipeMaterial, fieldName: string) {
    this.editingCorrectionId.set(null);
    this.reviewingCorrectionId.set(null);
    this.profession = material.profession;
    this.subjectType = 'recipe_material';
    this.contextKey = this.recipeMaterialContext(material.recipeId);
    this.recipeContextId = material.recipeId;
    this.subjectKey = String(material.itemId);
    this.fieldName = fieldName;
    this.correctedValue = '';
    this.evidenceKind = '';
    this.evidenceUrl = '';
    this.evidenceNote = '';
  }

  selectRecipe(recipe: ProfessionRecipe) {
    if (recipe.profession !== this.profession) return;
    const request = ++this.materialsRequest;
    this.selectedRecipeId.set(recipe.id);
    this.materials.set([]);
    this.materialsForRecipeId.set(null);
    this.loadingMaterials.set(true);
    this.error.set(null);
    this.api.recipeMaterials(recipe.id).subscribe({
      next: (materials) => {
        if (
          request !== this.materialsRequest ||
          this.selectedRecipeId() !== recipe.id ||
          this.profession !== recipe.profession
        ) {
          return;
        }
        this.materials.set(materials);
        this.materialsForRecipeId.set(recipe.id);
        this.loadingMaterials.set(false);
      },
      error: () => {
        if (
          request !== this.materialsRequest ||
          this.selectedRecipeId() !== recipe.id ||
          this.profession !== recipe.profession
        ) {
          return;
        }
        this.loadingMaterials.set(false);
        this.error.set('Recipe materials could not be loaded. Try again.');
      },
    });
  }

  private supportedFieldsFor(subjectType: string) {
    return this.fieldOptionsFor(subjectType).map((field) => field.value);
  }

  private fieldOptionsFor(subjectType: string) {
    switch (subjectType) {
      case 'training':
        return [
          { value: 'displayName', label: 'Display name' },
          { value: 'minimumSkill', label: 'Minimum skill' },
          { value: 'rankCap', label: 'Rank cap' },
        ];
      case 'recipe':
        return [
          { value: 'name', label: 'Recipe name' },
          { value: 'learnedSkill', label: 'Learned skill' },
          { value: 'outputQuantity', label: 'Output quantity' },
          { value: 'outputItemId', label: 'Output item ID' },
        ];
      case 'recipe_material':
        return [{ value: 'quantity', label: 'Material quantity' }];
      case 'gathering':
        return [
          { value: 'eligibilityStatus', label: 'Eligibility' },
          { value: 'minimumSkill', label: 'Minimum skill' },
        ];
      default:
        return [];
    }
  }

  private supportedSubjectTypes() {
    return ['training', 'recipe', 'recipe_material', 'gathering'];
  }

  resetCorrectionForm() {
    this.editingCorrectionId.set(null);
    this.reviewingCorrectionId.set(null);
    this.profession = 'Mining';
    this.subjectType = 'training';
    this.contextKey = '';
    this.recipeContextId = '';
    this.subjectKey = '';
    this.fieldName = 'displayName';
    this.correctedValue = '';
    this.evidenceKind = '';
    this.evidenceUrl = '';
    this.evidenceNote = '';
  }

  private saveWith<T>(request: Observable<T>, success: string, afterSuccess?: () => void) {
    const mutationRequest = ++this.mutationRequest;
    this.saving.set(true);
    this.error.set(null);
    request.subscribe({
      next: () => {
        if (mutationRequest !== this.mutationRequest) {
          this.load();
          return;
        }
        this.saving.set(false);
        this.notice.set(success);
        afterSuccess?.();
        this.load();
      },
      error: () => {
        if (mutationRequest !== this.mutationRequest) return;
        this.saving.set(false);
        this.error.set(
          'The reference change could not be saved. Check the identity, value and evidence, then try again.',
        );
      },
    });
  }

  private recipeMaterialContext(recipeId: string) {
    const canonicalId = recipeId.trim();
    return `recipe:${canonicalId.length}:${canonicalId}`;
  }

  private recipeIdFromContext(contextKey: string) {
    const separator = contextKey.indexOf(':', 'recipe:'.length);
    return separator < 0 ? '' : contextKey.slice(separator + 1);
  }
}
