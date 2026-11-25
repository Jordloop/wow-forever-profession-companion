import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { forkJoin, type Observable } from 'rxjs';
import {
  ApiService,
  type EffectiveReferenceField,
  type ReferenceCorrection,
} from '../../core/api.service';
import { workspaces } from '../../core/workspaces';
import { SourceAttribution, type DataSource } from '../../shared/source-attribution';

type ReferenceRow = {
  profession: string;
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
};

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
  promoted: boolean;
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

    @if (loading()) {
      <section class="panel" role="status">Loading reference data…</section>
    }
    @if (error()) {
      <section class="panel error" role="alert">{{ error() }}</section>
    }
    @if (notice()) {
      <section class="panel notice" role="status">{{ notice() }}</section>
    }

    <section class="panel">
      <h2>{{ editingCorrectionId() ? 'Update manual correction' : 'Add manual correction' }}</h2>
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
          <select [(ngModel)]="profession">
            <option value="Mining">Mining</option>
            <option value="Herbalism">Herbalism</option>
          </select>
        </label>
        <label
          >Subject
          <select [(ngModel)]="subjectType" (ngModelChange)="onSubjectTypeChange()">
            <option value="training">Training</option>
            <option value="recipe">Recipe</option>
            <option value="recipe_material">Recipe material</option>
            <option value="gathering">Gathering item</option>
          </select>
        </label>
        @if (subjectType === 'recipe_material') {
          <label
            >Canonical recipe ID
            <input [(ngModel)]="recipeContextId" autocomplete="off" />
          </label>
        }
        <label
          >{{ subjectKeyLabel() }}
          <input [(ngModel)]="subjectKey" autocomplete="off" />
        </label>
        <label
          >Field
          <select [(ngModel)]="fieldName">
            @for (field of supportedFields(); track field.value) {
              <option [value]="field.value">{{ field.label }}</option>
            }
          </select>
        </label>
        <label
          >Corrected value
          @if (fieldName === 'eligibilityStatus') {
            <select [(ngModel)]="correctedValue">
              <option value="UNKNOWN">UNKNOWN</option>
              <option value="ELIGIBLE">ELIGIBLE</option>
              <option value="INELIGIBLE">INELIGIBLE</option>
            </select>
          } @else {
            <input [(ngModel)]="correctedValue" inputmode="numeric" />
          }
        </label>
        <label
          >Evidence type
          <select [(ngModel)]="evidenceKind">
            <option value="">No evidence recorded</option>
            <option value="IN_GAME_OBSERVATION">In-game observation</option>
            <option value="EXTERNAL_REFERENCE">External reference</option>
            <option value="MANUAL_NOTE">Manual note</option>
          </select>
        </label>
        @if (evidenceKind === 'EXTERNAL_REFERENCE') {
          <label
            >Evidence URL
            <input [(ngModel)]="evidenceUrl" type="url" autocomplete="url" />
          </label>
        }
        @if (evidenceKind === 'IN_GAME_OBSERVATION' || evidenceKind === 'MANUAL_NOTE') {
          <label
            >Evidence note
            <textarea [(ngModel)]="evidenceNote"></textarea>
          </label>
        }
      </div>
      <div class="actions">
        <button (click)="saveCorrection()" [disabled]="saving()">Save correction</button>
        @if (editingCorrectionId()) {
          <button class="secondary" (click)="resetCorrectionForm()">Cancel edit</button>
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
          <select [(ngModel)]="assertionProfession">
            <option value="Mining">Mining</option>
            <option value="Herbalism">Herbalism</option>
          </select>
        </label>
        <label
          >Canonical item ID
          <input [(ngModel)]="assertionItemId" inputmode="numeric" />
        </label>
        <label
          >Minimum skill (optional)
          <input [(ngModel)]="assertionMinimumSkill" inputmode="numeric" />
        </label>
        <label
          >Eligibility
          <select [(ngModel)]="assertionEligibility">
            <option value="UNKNOWN">UNKNOWN</option>
            <option value="ELIGIBLE">ELIGIBLE</option>
            <option value="INELIGIBLE">INELIGIBLE</option>
          </select>
        </label>
        <label
          >Evidence type
          <select [(ngModel)]="assertionEvidenceKind">
            <option value="">No evidence recorded</option>
            <option value="IN_GAME_OBSERVATION">In-game observation</option>
            <option value="EXTERNAL_REFERENCE">External reference</option>
            <option value="MANUAL_NOTE">Manual note</option>
          </select>
        </label>
        @if (assertionEvidenceKind === 'EXTERNAL_REFERENCE') {
          <label
            >Evidence URL
            <input [(ngModel)]="assertionEvidenceUrl" type="url" autocomplete="url" />
          </label>
        }
        @if (
          assertionEvidenceKind === 'IN_GAME_OBSERVATION' || assertionEvidenceKind === 'MANUAL_NOTE'
        ) {
          <label
            >Evidence note
            <textarea [(ngModel)]="assertionEvidenceNote"></textarea>
          </label>
        }
      </div>
      <button (click)="saveAssertion()" [disabled]="saving()">Save gathering reference</button>
    </section>

    <h2>Effective reference values</h2>
    @if (!loading() && referenceRows().length === 0) {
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
            @if (field.value.correctionEvidenceUrl) {
              <a
                [href]="field.value.correctionEvidenceUrl"
                target="_blank"
                rel="noopener noreferrer"
              >
                Open correction evidence
              </a>
            }
            @if (field.value.correctionEvidenceNote) {
              <div>{{ field.value.correctionEvidenceNote }}</div>
            }
            <app-source-attribution [sources]="sourceNames(field.value.sources)" />
          </div>
        }
      </section>
    }

    <h2>Manual corrections and review items</h2>
    @if (!loading() && corrections().length === 0) {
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
          {{ correction.verificationStatus }}</small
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
        }
        @if (correction.evidenceNote) {
          <p>{{ correction.evidenceNote }}</p>
        }
        <div class="actions">
          @if (correction.state === 'ACTIVE') {
            <button class="secondary" (click)="editCorrection(correction)">Edit</button>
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
            <button class="secondary" (click)="reviewCorrection(correction)">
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
    @if (!loading() && assertions().length === 0) {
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
        <small
          >{{ assertion.verificationStatus }} ·
          {{ assertion.promoted ? 'Promoted' : 'Fallback only' }}</small
        >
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
          @if (assertion.verificationStatus === 'UNVERIFIED') {
            <button class="secondary" (click)="confirmAssertion(assertion)" [disabled]="saving()">
              Confirm as user
            </button>
          }
          @if (assertion.verificationStatus === 'USER_CONFIRMED') {
            <button class="secondary" (click)="togglePromotion(assertion)" [disabled]="saving()">
              {{ assertion.promoted ? 'Stop promotion' : 'Promote over known source' }}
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
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly referenceRows = signal<ReferenceRow[]>([]);
  readonly corrections = signal<ReferenceCorrection[]>([]);
  readonly assertions = signal<GatheringAssertion[]>([]);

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
    switch (this.subjectType) {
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
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      reference: this.api.professionReference(),
      corrections: this.api.corrections(),
      assertions: this.api.gatheringAssertions(),
    }).subscribe({
      next: (value) => {
        this.referenceRows.set(value.reference as ReferenceRow[]);
        this.corrections.set(value.corrections);
        this.assertions.set(value.assertions);
        this.loading.set(false);
      },
      error: () => {
        this.loading.set(false);
        this.error.set('Reference data could not be loaded. Try again.');
      },
    });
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
    if (!request.subjectKey || !request.fieldName || !request.correctedValue.trim()) {
      this.error.set('Subject, field and a non-blank corrected value are required.');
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
    this.profession = correction.profession ?? 'Mining';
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
    this.profession = correction.profession ?? 'Mining';
    this.subjectType =
      correction.subjectType === 'training' || correction.subjectType === 'recipe'
        ? correction.subjectType
        : 'recipe';
    this.contextKey = '';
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

  togglePromotion(assertion: GatheringAssertion) {
    const promoted = !assertion.promoted;
    this.saveWith(
      this.api.promoteGatheringAssertion(assertion.id, promoted),
      promoted
        ? 'Assertion promoted over known source values.'
        : 'Assertion returned to fallback precedence.',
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

  displayValue(value: unknown) {
    return value === null || value === undefined || value === '' ? 'Unknown' : String(value);
  }

  sourceNames(sources: EffectiveReferenceField['sources']): readonly DataSource[] {
    return sources.some((source) => source.provider?.toUpperCase() === 'FOREVERDB')
      ? ['foreverdb']
      : [];
  }

  assertionSources(assertion: GatheringAssertion): readonly DataSource[] {
    return assertion.provenance.includes('FOREVERDB') ? ['foreverdb'] : [];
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
    this.saving.set(true);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.saving.set(false);
        this.notice.set(success);
        afterSuccess?.();
        this.load();
      },
      error: () => {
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
