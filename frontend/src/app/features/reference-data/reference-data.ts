import { CommonModule } from '@angular/common';
import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  catchError,
  finalize,
  forkJoin,
  map,
  of,
  Subject,
  switchMap,
  timer,
  type Observable,
} from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  ApiService,
  type CatalogItem,
  type EffectiveReferenceField,
  type ProfessionRecipe,
  type ProfessionReference,
  type RecipeMaterial,
  type ReferenceCorrection,
  type ProviderSource,
} from '../../core/api.service';
import { workspaces } from '../../core/workspaces';
import {
  SourceAttribution,
  sourceAttribution,
  sourceAttributionForSources,
  sourceAttributionForValue,
  type DataSource,
} from '../../shared/source-attribution';
import { formatDateTime, formatMissing } from '../../shared/formatting';

const REVIEW_PAGE_SIZE = 12;
const BROWSE_PAGE_SIZE = 15;
const CORRECTION_PAGE_SIZE = 15;
const GATHERING_PAGE_SIZE = 12;
const CATALOG_SUGGESTION_LIMIT = 20;

type ReferenceView = 'review' | 'browse' | 'corrections' | 'gathering';
type GapStatus = 'MISSING' | 'UNRESOLVED' | 'CONFLICTING';

type GatheringAssertion = {
  id: number;
  profession: string;
  subjectKey: number;
  displayName: string;
  itemSourceProvider?: string | null;
  minimumSkill: number | null;
  eligibilityStatus: string;
  verificationStatus: string;
  evidenceKind: string;
  evidenceUrl: string | null;
  evidenceNote: string | null;
  confirmedAt: string | null;
  provenance: string;
};

type BrowseRecord =
  | {
      kind: 'reference';
      key: string;
      name: string;
      typeLabel: string;
      record: ProfessionReference;
    }
  | {
      kind: 'recipe';
      key: string;
      name: string;
      typeLabel: string;
      record: ProfessionRecipe;
    }
  | {
      kind: 'material';
      key: string;
      name: string;
      typeLabel: string;
      record: RecipeMaterial;
    };

type BrowseField = {
  name: string;
  label: string;
  value: unknown;
  field: EffectiveReferenceField | null;
};

type CatalogSearchRequest = {
  query: string;
  request: number;
};

type CatalogSearchResult = {
  request: number;
  items: CatalogItem[];
  error: boolean;
};

type ReferenceGap = {
  record: ProfessionReference | ProfessionRecipe | RecipeMaterial;
  name: string;
  fieldName: string;
  field: EffectiveReferenceField | null;
  status: GapStatus;
  reason: string;
};

@Component({
  selector: 'app-reference-data-page',
  imports: [CommonModule, FormsModule, SourceAttribution],
  templateUrl: './reference-data.html',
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
      .workspace-tabs {
        display: flex;
        gap: 5px;
        margin: 8px 0;
        padding-bottom: 6px;
        border-bottom: 1px solid var(--border);
      }
      .workspace-tabs button {
        padding: 4px 7px;
        border: 0;
        border-bottom: 2px solid transparent;
        border-radius: 0;
        background: transparent;
      }
      .workspace-tabs button.active {
        color: var(--accent);
        border-bottom-color: var(--accent);
      }
      .filter-bar {
        display: flex;
        align-items: end;
        flex-wrap: wrap;
        gap: 8px;
        margin: 10px 0 6px;
      }
      .filter-bar label {
        display: grid;
        gap: 3px;
        min-width: 120px;
        font-size: 12px;
      }
      .filter-bar .search-filter {
        flex: 1 1 200px;
      }
      .filter-bar input,
      .filter-bar select {
        width: 100%;
      }
      .master-detail {
        display: grid;
        gap: 8px;
        min-width: 0;
      }
      .review-layout {
        grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
      }
      .browse-layout {
        grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
      }
      .corrections-layout {
        grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
      }
      .list-panel,
      .detail-panel {
        min-width: 0;
      }
      h2 {
        margin: 0 0 6px;
        font-size: 15px;
      }
      h3 {
        margin: 10px 0 6px;
        font-size: 13px;
      }
      h4 {
        margin: 10px 0 4px;
        font-size: 12px;
      }
      .section-heading {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 8px;
        margin: 10px 0 6px;
      }
      .section-heading h2,
      .section-heading p {
        margin-bottom: 3px;
      }
      .form-grid {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 8px 12px;
      }
      .table-scroll {
        max-height: min(42vh, 360px);
        overflow: auto;
        overscroll-behavior: contain;
      }
      .detail-table-scroll {
        max-height: min(30vh, 250px);
      }
      table {
        width: 100%;
        border-collapse: separate;
        border-spacing: 0;
        text-align: left;
        table-layout: fixed;
        font-size: 12px;
      }
      th,
      td {
        height: 31px;
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
        overflow-wrap: anywhere;
      }
      tbody th {
        font-weight: normal;
      }
      thead th {
        position: sticky;
        top: 0;
        z-index: 1;
        background: var(--surface);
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
      .pagination,
      .page-controls {
        display: flex;
        align-items: center;
        gap: 6px;
      }
      .pagination {
        justify-content: space-between;
        margin-top: 6px;
        font-size: 12px;
      }
      .pagination button {
        min-width: 28px;
        padding: 2px 6px;
      }
      .loaded-count,
      .coverage-note {
        margin-top: 8px;
        color: var(--muted);
        font-size: 12px;
      }
      .detail-summary {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 8px;
        padding: 8px 0;
        border-top: 1px solid var(--border);
        border-bottom: 1px solid var(--border);
      }
      .detail-summary > div {
        min-width: 0;
      }
      .detail-label {
        display: block;
        color: var(--muted);
        font-size: 11px;
      }
      .detail-summary strong {
        display: block;
        overflow-wrap: anywhere;
      }
      .issue-explanation,
      .selected-details,
      .recipe-summary {
        margin: 8px 0;
        padding: 8px 0;
        border-bottom: 1px solid var(--border);
      }
      .recipe-summary {
        display: flex;
        flex-wrap: wrap;
        gap: 4px 12px;
        color: var(--muted);
        font-size: 12px;
      }
      .data-details {
        margin-top: 8px;
      }
      .data-details > summary {
        cursor: pointer;
        padding: 6px 0;
        color: var(--muted);
      }
      .data-grid {
        display: grid;
        grid-template-columns: max-content minmax(0, 1fr);
        gap: 4px 10px;
        margin: 6px 0;
        font-size: 12px;
      }
      .data-grid dt {
        color: var(--muted);
      }
      .data-grid dd {
        min-width: 0;
        margin: 0;
        overflow-wrap: anywhere;
      }
      .source-observation {
        margin: 6px 0;
        padding-left: 8px;
        border-left: 2px solid var(--border);
        font-size: 12px;
        overflow-wrap: anywhere;
      }
      .compact-details {
        border-top: 1px solid var(--border);
      }
      .materials-section {
        margin-top: 10px;
        padding-top: 8px;
        border-top: 1px solid var(--border);
      }
      .autocomplete {
        position: relative;
        min-width: 0;
      }
      .autocomplete label,
      .form-grid label {
        display: grid;
        gap: 4px;
        font-size: 12px;
      }
      .autocomplete input,
      .form-grid input,
      .form-grid select,
      .form-grid textarea {
        width: 100%;
        min-width: 0;
      }
      textarea {
        min-height: 70px;
      }
      .suggestions {
        position: absolute;
        z-index: 5;
        top: calc(100% + 4px);
        right: 0;
        left: 0;
        max-height: 240px;
        overflow: auto;
        border: 1px solid var(--border);
        border-radius: 4px;
        background: var(--surface);
        box-shadow: 0 4px 12px rgb(0 0 0 / 18%);
      }
      .suggestions p {
        margin: 0;
        padding: 8px;
      }
      .suggestions button {
        display: flex;
        width: 100%;
        padding: 7px 9px;
        border: 0;
        border-bottom: 1px solid var(--border);
        background: transparent;
        text-align: left;
      }
      .suggestions button.active,
      .suggestions button:hover {
        background: var(--control);
      }
      .actions {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin-top: 10px;
      }
      .secondary {
        background: transparent;
      }
      .danger,
      .error {
        color: var(--negative, #f88);
      }
      .notice {
        color: var(--positive);
      }
      .empty-state {
        color: var(--muted);
      }
      .dialog-backdrop {
        position: fixed;
        z-index: 20;
        inset: 0;
        display: grid;
        place-items: center;
        padding: 16px;
        background: rgb(0 0 0 / 60%);
      }
      .correction-dialog {
        width: min(640px, 100%);
        max-height: min(90vh, 760px);
        overflow: auto;
        margin: 0;
        box-shadow: 0 8px 24px rgb(0 0 0 / 35%);
      }
      @media (max-width: 800px) {
        .review-layout,
        .browse-layout,
        .corrections-layout {
          grid-template-columns: minmax(0, 1fr);
        }
      }
      @media (max-width: 520px) {
        .form-grid {
          grid-template-columns: minmax(0, 1fr);
        }
        .workspace-tabs {
          gap: 0;
        }
        .workspace-tabs button {
          padding: 4px 6px;
          font-size: 12px;
        }
        .section-heading {
          align-items: flex-start;
        }
      }
    `,
  ],
})
export class ReferenceDataPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'reference-data')!;
  readonly dateTime = formatDateTime;
  readonly REVIEW_PAGE_SIZE = REVIEW_PAGE_SIZE;
  readonly BROWSE_PAGE_SIZE = BROWSE_PAGE_SIZE;
  readonly CORRECTION_PAGE_SIZE = CORRECTION_PAGE_SIZE;
  readonly GATHERING_PAGE_SIZE = GATHERING_PAGE_SIZE;
  private readonly destroyRef = inject(DestroyRef);
  private readonly api = inject(ApiService);
  readonly attributionForProvider = sourceAttribution;
  readonly attributionForValue = sourceAttributionForValue;
  readonly attributionForSources = sourceAttributionForSources;
  readonly view = signal<ReferenceView>('review');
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
  readonly gaps = computed(() => this.computeGaps());
  readonly selectedGap = signal<ReferenceGap | null>(null);
  readonly correctionOpen = signal(false);
  readonly assertionOpen = signal(false);
  readonly issueTypeFilter = signal<GapStatus | 'ALL'>('ALL');
  readonly reviewSearch = signal('');
  readonly reviewPage = signal(0);
  readonly filteredGaps = computed(() => this.computeFilteredGaps());
  readonly visibleGaps = computed(() =>
    this.pageSlice(this.filteredGaps(), this.reviewPage(), REVIEW_PAGE_SIZE),
  );
  readonly browseTypeFilter = signal('ALL');
  readonly browseSearch = signal('');
  readonly browsePage = signal(0);
  readonly browseRecords = computed(() => this.computeBrowseRecords());
  readonly filteredBrowseRecords = computed(() => this.computeFilteredBrowseRecords());
  readonly visibleBrowseRecords = computed(() =>
    this.pageSlice(this.filteredBrowseRecords(), this.browsePage(), BROWSE_PAGE_SIZE),
  );
  readonly selectedBrowseRecord = signal<BrowseRecord | null>(null);
  readonly correctionProfessionFilter = signal('ALL');
  readonly correctionSearch = signal('');
  readonly correctionPage = signal(0);
  readonly filteredCorrections = computed(() => this.computeFilteredCorrections());
  readonly visibleCorrections = computed(() =>
    this.pageSlice(this.filteredCorrections(), this.correctionPage(), CORRECTION_PAGE_SIZE),
  );
  readonly selectedCorrection = signal<ReferenceCorrection | null>(null);
  readonly gatheringSearch = signal('');
  readonly gatheringPage = signal(0);
  readonly effectiveGatheringPage = signal(0);
  readonly filteredAssertions = computed(() => this.computeFilteredAssertions());
  readonly visibleAssertions = computed(() =>
    this.pageSlice(this.filteredAssertions(), this.gatheringPage(), GATHERING_PAGE_SIZE),
  );
  readonly filteredGatheringReferences = computed(() => this.computeFilteredGatheringReferences());
  readonly visibleGatheringReferences = computed(() =>
    this.pageSlice(
      this.filteredGatheringReferences(),
      this.effectiveGatheringPage(),
      GATHERING_PAGE_SIZE,
    ),
  );
  readonly selectedGatheringAssertion = signal<GatheringAssertion | null>(null);
  readonly assertionItem = signal<CatalogItem | null>(null);
  readonly catalogSearchTerm = signal('');
  readonly catalogSuggestions = signal<CatalogItem[]>([]);
  readonly catalogSearchLoading = signal(false);
  readonly catalogSearchCompleted = signal(false);
  readonly catalogSearchError = signal(false);
  readonly catalogSearchDismissed = signal(false);
  readonly activeSuggestionIndex = signal(-1);
  private readonly catalogSearchRequests = new Subject<CatalogSearchRequest>();
  private loadRequest = 0;
  private materialsRequest = 0;
  private mutationRequest = 0;
  private catalogSearchRequest = 0;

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
  assertionMinimumSkill = '';
  assertionEligibility = 'UNKNOWN';
  assertionEvidenceKind = '';
  assertionEvidenceUrl = '';
  assertionEvidenceNote = '';
  readonly editingCorrectionId = signal<number | null>(null);
  readonly reviewingCorrectionId = signal<number | null>(null);

  constructor() {
    this.catalogSearchRequests
      .pipe(
        switchMap(({ query, request }) => {
          if (query.length < 3) {
            return of<CatalogSearchResult>({ request, items: [], error: false });
          }
          return timer(250).pipe(
            switchMap(() =>
              this.api.items(query, CATALOG_SUGGESTION_LIMIT, 0).pipe(
                map((items): CatalogSearchResult => ({ request, items, error: false })),
                catchError(() => of<CatalogSearchResult>({ request, items: [], error: true })),
              ),
            ),
            finalize(() => {
              if (request === this.catalogSearchRequest) this.catalogSearchLoading.set(false);
            }),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        if (result.request !== this.catalogSearchRequest) return;
        this.catalogSuggestions.set(result.items);
        this.catalogSearchError.set(result.error);
        this.catalogSearchCompleted.set(true);
        this.catalogSearchLoading.set(false);
        this.activeSuggestionIndex.set(-1);
      });
    this.load();
  }

  retryLoad() {
    this.load();
  }

  pageCount(total: number, pageSize: number) {
    return Math.max(1, Math.ceil(total / pageSize));
  }

  private pageSlice<T>(items: T[], page: number, pageSize: number) {
    const start = page * pageSize;
    return items.slice(start, start + pageSize);
  }

  previousReviewPage() {
    this.reviewPage.update((page) => Math.max(0, page - 1));
  }

  nextReviewPage() {
    this.reviewPage.update((page) =>
      Math.min(this.pageCount(this.filteredGaps().length, REVIEW_PAGE_SIZE) - 1, page + 1),
    );
  }

  setIssueTypeFilter(value: GapStatus | 'ALL') {
    this.issueTypeFilter.set(value);
    this.reviewPage.set(0);
  }

  setReviewSearch(value: string) {
    this.reviewSearch.set(value);
    this.reviewPage.set(0);
  }

  private computeFilteredGaps() {
    const search = this.reviewSearch().trim().toLocaleLowerCase();
    return this.gaps().filter(
      (gap) =>
        (this.issueTypeFilter() === 'ALL' || gap.status === this.issueTypeFilter()) &&
        (!search || gap.name.toLocaleLowerCase().includes(search)),
    );
  }

  selectedGapKey() {
    const visible = this.visibleGaps();
    const selected = this.selectedGap();
    const selectedKey = selected ? this.gapKey(selected) : null;
    return visible.some((gap) => this.gapKey(gap) === selectedKey)
      ? selectedKey
      : visible[0]
        ? this.gapKey(visible[0])
        : null;
  }

  selectedGapForDetails() {
    const visible = this.visibleGaps();
    const selectedKey = this.selectedGapKey();
    return visible.find((gap) => this.gapKey(gap) === selectedKey) ?? visible[0] ?? null;
  }

  previousBrowsePage() {
    this.browsePage.update((page) => Math.max(0, page - 1));
  }

  nextBrowsePage() {
    this.browsePage.update((page) =>
      Math.min(this.pageCount(this.filteredBrowseRecords().length, BROWSE_PAGE_SIZE) - 1, page + 1),
    );
  }

  setBrowseTypeFilter(value: string) {
    this.browseTypeFilter.set(value);
    this.browsePage.set(0);
  }

  setBrowseSearch(value: string) {
    this.browseSearch.set(value);
    this.browsePage.set(0);
  }

  private computeBrowseRecords(): BrowseRecord[] {
    return [
      ...this.referenceRows().map((record): BrowseRecord => ({
        kind: 'reference',
        key: `reference:${record.subjectType}:${record.contextKey}:${record.subjectKey}`,
        name: this.referenceName(record),
        typeLabel: this.recordTypeLabel(record),
        record,
      })),
      ...this.recipes().map((record): BrowseRecord => ({
        kind: 'recipe',
        key: `recipe:${record.id}`,
        name: formatMissing(record.name),
        typeLabel: 'Recipe',
        record,
      })),
      ...(this.materialsForRecipeId() === this.selectedRecipeId()
        ? this.materials().map((record): BrowseRecord => ({
            kind: 'material',
            key: `material:${record.recipeId}:${record.itemId}`,
            name: record.name,
            typeLabel: 'Recipe material',
            record,
          }))
        : []),
    ];
  }

  private computeFilteredBrowseRecords() {
    const type = this.browseTypeFilter();
    const search = this.browseSearch().trim().toLocaleLowerCase();
    return this.browseRecords().filter((entry) => {
      const entryType =
        entry.kind === 'reference'
          ? entry.record.subjectType
          : entry.kind === 'material'
            ? 'recipe_material'
            : entry.kind;
      return (
        (type === 'ALL' || type === entryType) &&
        (!search || entry.name.toLocaleLowerCase().includes(search))
      );
    });
  }

  selectedBrowseRecordKey() {
    const visible = this.visibleBrowseRecords();
    const selectedKey = this.selectedBrowseRecord()?.key ?? null;
    return visible.some((entry) => entry.key === selectedKey)
      ? selectedKey
      : (visible[0]?.key ?? null);
  }

  selectedBrowseForDetails() {
    const visible = this.visibleBrowseRecords();
    const selectedKey = this.selectedBrowseRecordKey();
    return visible.find((entry) => entry.key === selectedKey) ?? visible[0] ?? null;
  }

  selectBrowseRecord(entry: BrowseRecord) {
    this.selectedBrowseRecord.set(entry);
    if (entry.kind === 'recipe') this.selectRecipe(entry.record);
  }

  selectBrowseMaterial(material: RecipeMaterial) {
    const entry = this.browseRecords().find(
      (candidate) =>
        candidate.kind === 'material' &&
        candidate.record.recipeId === material.recipeId &&
        candidate.record.itemId === material.itemId,
    );
    if (entry) this.selectedBrowseRecord.set(entry);
  }

  inspectGatheringReference(reference: ProfessionReference) {
    const entry = this.browseRecords().find(
      (candidate) =>
        candidate.kind === 'reference' &&
        candidate.record.subjectType === reference.subjectType &&
        candidate.record.contextKey === reference.contextKey &&
        candidate.record.subjectKey === reference.subjectKey,
    );
    if (entry) {
      this.view.set('browse');
      this.browseTypeFilter.set('ALL');
      this.browseSearch.set('');
      this.browsePage.set(0);
      this.selectedBrowseRecord.set(entry);
    }
  }

  previousCorrectionPage() {
    this.correctionPage.update((page) => Math.max(0, page - 1));
  }

  nextCorrectionPage() {
    this.correctionPage.update((page) =>
      Math.min(
        this.pageCount(this.filteredCorrections().length, CORRECTION_PAGE_SIZE) - 1,
        page + 1,
      ),
    );
  }

  setCorrectionProfessionFilter(value: string) {
    this.correctionProfessionFilter.set(value);
    this.correctionPage.set(0);
  }

  setCorrectionSearch(value: string) {
    this.correctionSearch.set(value);
    this.correctionPage.set(0);
  }

  private computeFilteredCorrections() {
    const profession = this.correctionProfessionFilter();
    const search = this.correctionSearch().trim().toLocaleLowerCase();
    return this.corrections().filter((correction) => {
      const name = this.correctionRecordName(correction);
      return (
        (profession === 'ALL' ||
          (profession === 'UNRESOLVED'
            ? !correction.profession
            : correction.profession === profession)) &&
        (!search ||
          `${name} ${this.fieldLabel(correction.fieldName)} ${correction.correctedValue ?? ''}`
            .toLocaleLowerCase()
            .includes(search))
      );
    });
  }

  selectedCorrectionId() {
    const visible = this.visibleCorrections();
    const selectedId = this.selectedCorrection()?.id ?? null;
    return visible.some((correction) => correction.id === selectedId)
      ? selectedId
      : (visible[0]?.id ?? null);
  }

  selectedCorrectionForDetails() {
    const visible = this.visibleCorrections();
    const selectedId = this.selectedCorrectionId();
    return visible.find((correction) => correction.id === selectedId) ?? visible[0] ?? null;
  }

  previousGatheringPage() {
    this.gatheringPage.update((page) => Math.max(0, page - 1));
  }

  nextGatheringPage() {
    this.gatheringPage.update((page) =>
      Math.min(this.pageCount(this.filteredAssertions().length, GATHERING_PAGE_SIZE) - 1, page + 1),
    );
  }

  previousEffectiveGatheringPage() {
    this.effectiveGatheringPage.update((page) => Math.max(0, page - 1));
  }

  nextEffectiveGatheringPage() {
    this.effectiveGatheringPage.update((page) =>
      Math.min(
        this.pageCount(this.filteredGatheringReferences().length, GATHERING_PAGE_SIZE) - 1,
        page + 1,
      ),
    );
  }

  setGatheringSearch(value: string) {
    this.gatheringSearch.set(value);
    this.gatheringPage.set(0);
    this.effectiveGatheringPage.set(0);
  }

  private computeFilteredAssertions() {
    const search = this.gatheringSearch().trim().toLocaleLowerCase();
    return this.assertions().filter(
      (assertion) => !search || assertion.displayName.toLocaleLowerCase().includes(search),
    );
  }

  selectedAssertionId() {
    const visible = this.visibleAssertions();
    const selectedId = this.selectedGatheringAssertion()?.id ?? null;
    return visible.some((assertion) => assertion.id === selectedId)
      ? selectedId
      : (visible[0]?.id ?? null);
  }

  selectedAssertionForDetails() {
    const visible = this.visibleAssertions();
    const selectedId = this.selectedAssertionId();
    return visible.find((assertion) => assertion.id === selectedId) ?? visible[0] ?? null;
  }

  private computeFilteredGatheringReferences() {
    const search = this.gatheringSearch().trim().toLocaleLowerCase();
    return this.referenceRows().filter(
      (reference) =>
        reference.subjectType === 'gathering' &&
        (!search || this.referenceName(reference).toLocaleLowerCase().includes(search)),
    );
  }

  openNewCorrection() {
    if (!this.editingCorrectionId() && !this.reviewingCorrectionId()) {
      this.resetCorrectionForm();
    }
    this.correctionOpen.set(true);
  }

  closeCorrectionForm() {
    if (this.saving()) return;
    this.correctionOpen.set(false);
  }

  cancelCorrectionEdit() {
    this.resetCorrectionForm();
    this.correctionOpen.set(false);
  }

  openAssertionForm() {
    this.assertionOpen.set(true);
  }

  closeAssertionForm() {
    if (this.saving()) return;
    this.assertionOpen.set(false);
  }

  onCatalogSearchInput(event: Event): void {
    const target = event.currentTarget;
    if (!(target instanceof HTMLInputElement)) return;
    const query = target.value.trim();
    const request = ++this.catalogSearchRequest;
    this.catalogSearchTerm.set(target.value);
    this.assertionItem.set(null);
    this.catalogSearchDismissed.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchError.set(false);
    this.catalogSuggestions.set([]);
    this.activeSuggestionIndex.set(-1);
    this.catalogSearchLoading.set(query.length >= 3);
    this.catalogSearchRequests.next({ query, request });
  }

  retryCatalogSearch() {
    const query = this.catalogSearchTerm().trim();
    if (query.length < 3) return;
    const request = ++this.catalogSearchRequest;
    this.catalogSearchError.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchLoading.set(true);
    this.catalogSearchRequests.next({ query, request });
  }

  showCatalogSearchPanel() {
    return (
      this.catalogSearchTerm().trim().length >= 3 &&
      !this.catalogSearchDismissed() &&
      (this.catalogSearchLoading() || this.catalogSearchError() || this.catalogSearchCompleted())
    );
  }

  catalogSuggestionId(index: number) {
    return `reference-data-catalog-option-${index}`;
  }

  activeSuggestionId() {
    const index = this.activeSuggestionIndex();
    return index >= 0 ? this.catalogSuggestionId(index) : null;
  }

  setActiveSuggestion(index: number) {
    if (this.catalogSuggestions()[index]) this.activeSuggestionIndex.set(index);
  }

  onCatalogSearchKeydown(event: KeyboardEvent) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      if (!this.showCatalogSearchPanel()) return;
      event.preventDefault();
      const increment = event.key === 'ArrowDown' ? 1 : -1;
      const lastIndex = this.catalogSuggestions().length - 1;
      this.activeSuggestionIndex.update((index) =>
        index < 0
          ? increment > 0
            ? 0
            : lastIndex
          : Math.max(0, Math.min(lastIndex, index + increment)),
      );
      return;
    }
    if (event.key === 'Enter' && this.showCatalogSearchPanel()) {
      const item = this.catalogSuggestions()[this.activeSuggestionIndex()];
      if (!item) return;
      event.preventDefault();
      this.selectCatalogItem(item);
      return;
    }
    if (event.key === 'Escape' && this.showCatalogSearchPanel()) {
      event.preventDefault();
      this.catalogSearchDismissed.set(true);
      this.activeSuggestionIndex.set(-1);
    }
  }

  selectCatalogItem(item: CatalogItem) {
    this.assertionItem.set(item);
    this.catalogSearchTerm.set(item.name);
    this.catalogSearchDismissed.set(true);
    this.activeSuggestionIndex.set(-1);
  }

  private clearCatalogSearch() {
    const request = ++this.catalogSearchRequest;
    this.catalogSearchRequests.next({ query: '', request });
    this.assertionItem.set(null);
    this.catalogSearchTerm.set('');
    this.catalogSuggestions.set([]);
    this.catalogSearchLoading.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchError.set(false);
    this.catalogSearchDismissed.set(true);
    this.activeSuggestionIndex.set(-1);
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
        this.selectedGap.set(null);
        this.selectedBrowseRecord.set(null);
        this.selectedCorrection.set(null);
        this.selectedGatheringAssertion.set(null);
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
    this.selectedGap.set(null);
    this.selectedBrowseRecord.set(null);
    this.selectedCorrection.set(null);
    this.selectedGatheringAssertion.set(null);
    this.reviewPage.set(0);
    this.browsePage.set(0);
    this.correctionPage.set(0);
    this.gatheringPage.set(0);
    this.effectiveGatheringPage.set(0);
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
      () => {
        this.resetCorrectionForm();
        this.correctionOpen.set(false);
      },
    );
  }

  saveAssertion() {
    const canonicalItemId = this.assertionItem()?.id ?? Number.NaN;
    const minimumSkill = this.assertionMinimumSkill.trim()
      ? Number(this.assertionMinimumSkill)
      : null;
    if (
      !Number.isSafeInteger(canonicalItemId) ||
      canonicalItemId <= 0 ||
      (minimumSkill !== null && (!Number.isInteger(minimumSkill) || minimumSkill < 0))
    ) {
      this.error.set(
        'Select an existing catalog item and enter a non-negative minimum skill or leave it blank.',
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
        this.clearCatalogSearch();
        this.assertionMinimumSkill = '';
        this.assertionEligibility = 'UNKNOWN';
        this.assertionEvidenceKind = '';
        this.assertionEvidenceUrl = '';
        this.assertionEvidenceNote = '';
        this.assertionOpen.set(false);
      },
    );
  }

  editCorrection(correction: ReferenceCorrection) {
    this.correctionOpen.set(true);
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
    this.correctionOpen.set(true);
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
      'Correction marked as user-confirmed; this is not independent verification.',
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
      'Assertion marked as user-confirmed; this is not independent verification.',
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

  fieldLabel(name: string) {
    const labels: Record<string, string> = {
      displayName: 'Display name',
      minimumSkill: 'Minimum skill',
      rankCap: 'Rank cap',
      eligibilityStatus: 'Eligibility',
      learnedSkill: 'Required skill',
      outputQuantity: 'Output quantity',
      outputItemId: 'Output item',
      quantity: 'Material quantity',
      name: 'Name',
    };
    return labels[name] ?? name.replace(/([a-z])([A-Z])/g, '$1 $2');
  }

  gapStatusLabel(status: GapStatus) {
    switch (status) {
      case 'MISSING':
        return 'Missing';
      case 'UNRESOLVED':
        return 'Unresolved';
      case 'CONFLICTING':
        return 'Conflicting';
    }
  }

  recordTypeLabel(record: ProfessionReference | ProfessionRecipe | RecipeMaterial) {
    if ('subjectType' in record) return this.subjectTypeLabel(record.subjectType);
    if ('outputQuantity' in record) return 'Recipe';
    return 'Recipe material';
  }

  subjectTypeLabel(value: string) {
    switch (value) {
      case 'training':
        return 'Training rank';
      case 'gathering':
        return 'Gathering resource';
      case 'recipe':
        return 'Recipe';
      case 'recipe_material':
        return 'Recipe material';
      default:
        return this.humanize(value);
    }
  }

  precedenceLabel(value: string | null | undefined) {
    switch (value) {
      case 'MANUAL':
        return 'Manual override';
      case 'PRIMARY_SOURCE':
        return 'Provider';
      default:
        return this.humanize(value);
    }
  }

  verificationLabel(value: string | null | undefined) {
    switch (value) {
      case 'UNVERIFIED':
        return 'Unverified';
      case 'USER_CONFIRMED':
        return 'User-confirmed';
      case 'VERIFIED':
        return 'Verified';
      default:
        return this.humanize(value);
    }
  }

  eligibilityLabel(value: unknown) {
    switch (value) {
      case 'UNKNOWN':
      case null:
      case undefined:
      case '':
        return 'Unknown';
      case 'ELIGIBLE':
        return 'Eligible';
      case 'INELIGIBLE':
        return 'Ineligible';
      default:
        return this.humanize(String(value));
    }
  }

  evidenceLabel(value: string | null | undefined) {
    switch (value) {
      case 'IN_GAME_OBSERVATION':
        return 'In-game observation';
      case 'EXTERNAL_REFERENCE':
        return 'External reference';
      case 'MANUAL_NOTE':
        return 'Manual note';
      default:
        return value ? this.humanize(value) : 'No evidence recorded';
    }
  }

  correctionStatusLabel(correction: ReferenceCorrection) {
    if (correction.state === 'ORPHANED' || correction.resolutionIssue) {
      return 'Orphaned · Needs review';
    }
    if (correction.state === 'ACTIVE') {
      return correction.verificationStatus === 'USER_CONFIRMED'
        ? 'Active · User-confirmed'
        : 'Active · Unverified';
    }
    return this.humanize(correction.state);
  }

  providerLabel(value: string | null | undefined) {
    switch (value) {
      case 'FOREVERDB':
        return 'ForeverDB';
      case 'TK':
        return 'Auction House TK';
      case 'BLIZZARD':
        return 'Blizzard';
      default:
        return this.humanize(value);
    }
  }

  private humanize(value: string | null | undefined) {
    if (!value) return '--';
    return value
      .toLocaleLowerCase()
      .split('_')
      .map((part) => part.charAt(0).toLocaleUpperCase() + part.slice(1))
      .join(' ');
  }

  referenceName(reference: ProfessionReference) {
    return reference.displayName || reference.sourceDisplayName || reference.subjectKey;
  }

  recordIdentity(record: ProfessionReference | ProfessionRecipe | RecipeMaterial) {
    if ('subjectType' in record) return record.subjectKey;
    if ('outputQuantity' in record) return record.id;
    return `${record.recipeId} · ${record.itemId}`;
  }

  browseFieldRows(record: ProfessionReference | ProfessionRecipe | RecipeMaterial): BrowseField[] {
    if ('subjectType' in record) {
      const standardFields = ['displayName', 'minimumSkill', 'rankCap', 'eligibilityStatus'];
      const names = [...new Set([...standardFields, ...Object.keys(record.fields)])];
      return names.map((name) => ({
        name,
        label: this.fieldLabel(name),
        value: record.fields[name]
          ? record.fields[name].effectiveValue
          : this.recordFieldValue(record, name),
        field: record.fields[name] ?? null,
      }));
    }
    if ('outputQuantity' in record) {
      const standardFields = ['name', 'learnedSkill', 'outputQuantity', 'outputItemId'];
      const names = [...new Set([...standardFields, ...Object.keys(record.effectiveFields)])];
      return names.map((name) => ({
        name,
        label: this.fieldLabel(name),
        value: record.effectiveFields[name]
          ? record.effectiveFields[name].effectiveValue
          : this.recordFieldValue(record, name),
        field: record.effectiveFields[name] ?? null,
      }));
    }
    const names = [...new Set(['quantity', ...Object.keys(record.effectiveFields)])];
    return names.map((name) => ({
      name,
      label: this.fieldLabel(name),
      value: record.effectiveFields[name]
        ? record.effectiveFields[name].effectiveValue
        : this.recordFieldValue(record, name),
      field: record.effectiveFields[name] ?? null,
    }));
  }

  fieldSourceLabel(
    field: EffectiveReferenceField | null,
    record: ProfessionReference | ProfessionRecipe | RecipeMaterial,
    fieldName: string,
  ) {
    if (field?.unresolved) return 'Unresolved';
    if (field?.precedence === 'MANUAL') return 'Manual override';
    const value = field ? field.effectiveValue : this.recordFieldValue(record, fieldName);
    if (fieldName === 'eligibilityStatus' && value === 'UNKNOWN') return 'Unresolved';
    if (value === null || value === undefined || value === '' || value === 'UNKNOWN') {
      return 'Missing';
    }
    if (field?.precedence === 'PRIMARY_SOURCE') return 'Provider';
    if ('subjectType' in record) {
      return field?.sourceProvider || record.itemSourceProvider || record.provenance
        ? 'Provider'
        : 'Unresolved';
    }
    if ('outputQuantity' in record) {
      return field?.sourceProvider || record.sourceProvider || record.provenance
        ? 'Provider'
        : 'Unresolved';
    }
    return field?.sourceProvider || record.itemSourceProvider || record.provenance
      ? 'Provider'
      : 'Unresolved';
  }

  browseFieldAttribution(
    field: EffectiveReferenceField | null,
    record: ProfessionReference | ProfessionRecipe | RecipeMaterial,
  ): readonly DataSource[] {
    if (field?.precedence === 'MANUAL') return [];
    if (field?.sourceProvider || field?.provenance) {
      return this.attributionForProvider(field.sourceProvider, field.provenance);
    }
    if (field?.sources.length) return this.attributionForSources(field.sources);
    if ('subjectType' in record) {
      if (field) return [];
      return this.attributionForProvider(record.itemSourceProvider, record.provenance);
    }
    if ('outputQuantity' in record) {
      return this.attributionForProvider(record.sourceProvider, record.provenance);
    }
    return this.attributionForProvider(record.itemSourceProvider, record.provenance);
  }

  providerSourcesForField(field: EffectiveReferenceField | null) {
    return field ? this.providerSourcesForSources(field.sources) : [];
  }

  recipeOutput(recipe: ProfessionRecipe) {
    if (recipe.outputQuantityMin != null || recipe.outputQuantityMax != null) {
      return `${formatMissing(recipe.outputQuantityMin)}–${formatMissing(recipe.outputQuantityMax)}`;
    }
    return formatMissing(recipe.outputQuantity);
  }

  recipeThresholds(recipe: ProfessionRecipe) {
    const thresholds = [
      recipe.skillOrange,
      recipe.skillYellow,
      recipe.skillGreen,
      recipe.skillGrey,
    ];
    return thresholds.some((value) => value != null)
      ? thresholds.map((value) => formatMissing(value)).join(' / ')
      : formatMissing(recipe.learnedSkill);
  }

  correctionRecordName(correction: ReferenceCorrection) {
    const reference = this.referenceRows().find(
      (record) =>
        record.profession === correction.profession &&
        record.subjectType === correction.subjectType &&
        record.contextKey === correction.contextKey &&
        record.subjectKey === correction.subjectKey,
    );
    if (reference) return this.referenceName(reference);
    if (correction.subjectType === 'recipe') {
      const recipe = this.recipes().find((record) => record.id === correction.subjectKey);
      if (recipe) return formatMissing(recipe.name);
    }
    if (correction.subjectType === 'recipe_material') {
      const recipeId = this.recipeIdFromContext(correction.contextKey);
      const material = this.materials().find(
        (record) => record.recipeId === recipeId && String(record.itemId) === correction.subjectKey,
      );
      if (material) return material.name;
    }
    return correction.profession ? correction.subjectKey : 'Profession unresolved';
  }

  correctionSourceValue(correction: ReferenceCorrection) {
    const reference = this.referenceRows().find(
      (record) =>
        record.profession === correction.profession &&
        record.subjectType === correction.subjectType &&
        record.contextKey === correction.contextKey &&
        record.subjectKey === correction.subjectKey,
    );
    if (reference) {
      const field = reference.fields[correction.fieldName];
      return field ? field.sourceValue : this.recordFieldValue(reference, correction.fieldName);
    }
    if (correction.subjectType === 'recipe') {
      const recipe = this.recipes().find((record) => record.id === correction.subjectKey);
      if (recipe) {
        const field = recipe.effectiveFields[correction.fieldName];
        return field ? field.sourceValue : this.recordFieldValue(recipe, correction.fieldName);
      }
    }
    if (correction.subjectType === 'recipe_material') {
      const recipeId = this.recipeIdFromContext(correction.contextKey);
      const material = this.materials().find(
        (record) => record.recipeId === recipeId && String(record.itemId) === correction.subjectKey,
      );
      if (material) {
        const field = material.effectiveFields[correction.fieldName];
        return field ? field.sourceValue : this.recordFieldValue(material, correction.fieldName);
      }
    }
    return null;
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

  private computeGaps(): ReferenceGap[] {
    const records: Array<ProfessionReference | ProfessionRecipe | RecipeMaterial> = [
      ...this.referenceRows(),
      ...this.recipes(),
      ...this.materials(),
    ];
    return records.flatMap((record) => {
      const fields = 'fields' in record ? record.fields : record.effectiveFields;
      const fieldNames =
        'subjectType' in record
          ? this.supportedFieldsFor(record.subjectType)
          : 'outputQuantity' in record
            ? this.supportedFieldsFor('recipe')
            : this.supportedFieldsFor('recipe_material');
      const name =
        'subjectType' in record
          ? record.displayName || record.sourceDisplayName || record.subjectKey
          : record.name || ('id' in record ? record.id : String(record.itemId));
      return fieldNames.flatMap((fieldName) => {
        const field = fields[fieldName] ?? null;
        const effectiveValue = field
          ? field.effectiveValue
          : this.recordFieldValue(record, fieldName);
        const values = new Set(
          (field?.sources ?? [])
            .filter((source) => source.value !== null && source.value !== undefined)
            .map((source) => JSON.stringify(source.value)),
        );
        const missing =
          effectiveValue === null ||
          effectiveValue === undefined ||
          effectiveValue === '' ||
          effectiveValue === 'UNKNOWN';
        const status: GapStatus | null =
          values.size > 1
            ? 'CONFLICTING'
            : field?.unresolved
              ? 'UNRESOLVED'
              : missing
                ? 'MISSING'
                : null;
        if (!status) return [];
        const reason =
          status === 'CONFLICTING'
            ? 'Conflicting source observations'
            : status === 'UNRESOLVED'
              ? 'The existing value or correction is unresolved.'
              : 'The source value is missing.';
        return [{ record, name, fieldName, field, status, reason }];
      });
    });
  }

  recordFieldValue(
    record: ProfessionReference | ProfessionRecipe | RecipeMaterial,
    fieldName: string,
  ): unknown {
    if ('subjectType' in record) {
      if (fieldName === 'displayName') return record.displayName;
      if (fieldName === 'minimumSkill') return record.minimumSkill;
      if (fieldName === 'rankCap') return record.rankCap;
      if (fieldName === 'eligibilityStatus') return record.eligibilityStatus;
    } else if ('outputQuantity' in record) {
      if (fieldName === 'name') return record.name;
      if (fieldName === 'learnedSkill') return record.learnedSkill;
      if (fieldName === 'outputQuantity') return record.outputQuantity;
      if (fieldName === 'outputItemId') return record.outputItemId;
    } else if (fieldName === 'quantity') return record.quantity;
    return null;
  }

  correctGap(gap: ReferenceGap): void {
    if ('subjectType' in gap.record) this.beginCorrection(gap.record, gap.fieldName);
    else if ('outputQuantity' in gap.record) this.beginRecipeCorrection(gap.record, gap.fieldName);
    else this.beginMaterialCorrection(gap.record, gap.fieldName);
  }

  gapKey(gap: ReferenceGap): string {
    const record = gap.record;
    const identity =
      'subjectType' in record
        ? `${record.subjectType}:${record.contextKey}:${record.subjectKey}`
        : 'id' in record
          ? `recipe:${record.id}`
          : `material:${record.recipeId}:${record.itemId}`;
    return `${record.profession}:${identity}:${gap.fieldName}`;
  }

  gapNameSources(gap: ReferenceGap): readonly DataSource[] {
    const record = gap.record;
    if ('subjectType' in record) {
      const field = record.fields['displayName'];
      if (!record.displayName && record.sourceDisplayName)
        return record.sourceDisplayNameFromCatalog
          ? this.attributionForProvider(record.itemSourceProvider)
          : this.attributionForValue(field?.sources ?? [], record.sourceDisplayName);
      return field?.precedence === 'PRIMARY_SOURCE'
        ? this.attributionForProvider(field.sourceProvider, field.provenance)
        : [];
    }
    if ('outputQuantity' in record) {
      const field = record.effectiveFields['name'];
      return field?.precedence === 'PRIMARY_SOURCE'
        ? this.attributionForProvider(field.sourceProvider, field.provenance)
        : [];
    }
    return this.attributionForProvider(record.itemSourceProvider);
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
    return value === 'UNKNOWN' ? '--' : formatMissing(value);
  }

  fieldValue(fieldName: string, value: unknown) {
    return fieldName === 'eligibilityStatus'
      ? this.eligibilityLabel(value)
      : this.displayValue(value);
  }

  readonly formatMissing = formatMissing;

  beginAssertionCorrection(assertion: GatheringAssertion, fieldName: string) {
    this.correctionOpen.set(true);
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
    this.correctionOpen.set(true);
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
    this.correctionOpen.set(true);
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
    this.correctionOpen.set(true);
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
