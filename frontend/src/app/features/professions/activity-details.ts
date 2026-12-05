import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { catchError, from, map, mergeMap, of, toArray } from 'rxjs';
import {
  ApiService,
  type CatalogItem,
  Character,
  EffectiveReferenceField,
  type MarketItem,
  ProfessionRecipe,
  ProfessionReference,
  RecipeMaterial,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import {
  formatCount,
  formatCurrency,
  formatDateTime,
  formatMissing,
  formatRelativeTime,
} from '../../shared/formatting';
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
  imports: [NgTemplateOutlet, RouterLink, SourceAttribution],
  template: `
    @if (recipe(); as item) {
      <h2>{{ formatMissing(item.name) }}</h2>
      <p>Required skill: {{ count(item.learnedSkill) }} · Output: {{ output(item) }}</p>
      <p>Eligibility: -- · Complete crafts supported: {{ count(crafts()) }}</p>
      <p class="muted">
        Eligibility requires more than a skill threshold; recipe knowledge is not available.
      </p>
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
                <th>Market price</th>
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
                  <td>{{ money(median(markets()[material.itemId])) }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
      <h3>Crafting economics</h3>
      <p class="muted">
        Per craft · Median asking prices. Economics are unavailable until calculation and fee rules
        are implemented.
      </p>
      <div class="summary-stats">
        <div><span>Material value</span><strong>--</strong></div>
        <div><span>Output value</span><strong>--</strong></div>
        <div><span>Auction fee</span><strong>--</strong></div>
        <div><span>Cash required</span><strong>--</strong></div>
        <div><span>Estimated net sale proceeds</span><strong>--</strong></div>
        <div><span>Estimated economic profit</span><strong>--</strong></div>
      </div>
      <p>
        Oldest market snapshot: {{ dateTime(recipeSnapshot()) }}
        <span class="muted">{{ relativeTime(recipeSnapshot()) }}</span>
      </p>
      @if (item.outputItemId != null) {
        <a routerLink="/market" [queryParams]="{ itemId: item.outputItemId }"
          >View output in Market</a
        >
      }
      @if (marketError()) {
        <p class="error" role="alert">{{ marketError() }}</p>
      } @else if (marketLoading()) {
        <p role="status">Loading market snapshots…</p>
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
        @if (item.outputItemId != null) {
          <ng-container
            *ngTemplateOutlet="marketDetails; context: { $implicit: markets()[item.outputItemId] }"
          />
        }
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
          <ng-container
            *ngTemplateOutlet="marketDetails; context: { $implicit: markets()[material.itemId] }"
          />
        }
      </details>
    } @else if (reference(); as item) {
      <h2>{{ referenceName(item) }}</h2>
      <p>Minimum skill: {{ count(item.minimumSkill) }} · Eligibility: {{ eligibility(item) }}</p>
      @if (resourceId(); as itemId) {
        <button
          type="button"
          class="star"
          [disabled]="watchLoading() || watchPending() || !!watchError()"
          [attr.aria-label]="watchLabel(itemId, referenceName(item))"
          [attr.aria-pressed]="isWatched(itemId)"
          (click)="toggleWatch(itemId)"
        >
          {{ isWatched(itemId) ? '★' : '☆' }}
        </button>
        @if (watchError()) {
          <p class="error" role="alert">
            {{ watchError() }} <button type="button" (click)="loadWatchlist()">Retry</button>
          </p>
        }
        <div class="summary-stats">
          <div>
            <span>Owned</span><strong>{{ count(owned(itemId)) }}</strong>
          </div>
          <div>
            <span>Lowest asking price</span
            ><strong>{{ money(markets()[itemId]?.minimumCopper) }}</strong>
          </div>
          <div>
            <span>Median asking price</span><strong>{{ money(median(markets()[itemId])) }}</strong>
          </div>
          <div>
            <span>Vendor sell</span><strong>{{ money(catalogItem()?.vendorSellCopper) }}</strong>
          </div>
          <div>
            <span>Listed units</span
            ><strong>{{
              count(markets()[itemId]?.supplyComplete ? markets()[itemId]?.supply : null)
            }}</strong>
          </div>
          <div>
            <span>Auction count</span><strong>{{ count(markets()[itemId]?.listingCount) }}</strong>
          </div>
          <div>
            <span>Estimated stock value</span><strong>{{ money(stockValue(itemId)) }}</strong>
          </div>
        </div>
        <p>
          Market snapshot: {{ dateTime(markets()[itemId]?.observedAt) }}
          <span class="muted">{{ relativeTime(markets()[itemId]?.observedAt) }}</span>
        </p>
        <a routerLink="/market" [queryParams]="{ itemId: itemId }">View in Market</a>
        @if (marketError()) {
          <p class="error" role="alert">{{ marketError() }}</p>
        } @else if (marketLoading()) {
          <p role="status">Loading market snapshot…</p>
        }
        @if (catalogError()) {
          <p class="error" role="alert">{{ catalogError() }}</p>
        }
      }
      <details>
        <summary>Data details</summary>
        @if (!item.displayName && item.sourceDisplayName) {
          <p>Source label is evidence only; no eligible effective label is available.</p>
        }
        <app-source-attribution [sources]="attribution(item.itemSourceProvider, item.provenance)" />
        @if (catalogItem(); as catalog) {
          <p>
            Vendor sell source: {{ formatMissing(catalog.vendorSellSourceProvider) }} · Observed:
            {{ dateTime(catalog.vendorSellSourceObservedAt) }} · Retrieved:
            {{ dateTime(catalog.vendorSellRetrievedAt) }}
          </p>
          <app-source-attribution
            label="Vendor sell:"
            [sources]="attribution(catalog.vendorSellSourceProvider)"
            [providerSources]="catalog.vendorSellSources ?? []"
          />
        }
        @if (resourceId(); as itemId) {
          <ng-container
            *ngTemplateOutlet="marketDetails; context: { $implicit: markets()[itemId] }"
          />
        }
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
    <ng-template #marketDetails let-market>
      @if (market) {
        <p>
          Market provenance: {{ formatMissing(market.provenance) }} · Observed:
          {{ dateTime(market.observedAt) }} · Retrieved: {{ dateTime(market.retrievedAt) }} ·
          Published: {{ dateTime(market.publishedAt) }}
        </p>
        <app-source-attribution label="Market:" [sources]="attribution(null, market.provenance)" />
        @if (market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
          <p>
            TK data is derived from Blizzard data; TK is not affiliated with or endorsed by
            Blizzard.
          </p>
        }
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
        table-layout: fixed;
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
        overflow-wrap: anywhere;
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
      .summary-stats {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
        gap: 8px 12px;
        font-size: 12px;
        margin: 8px 0;
      }
      .summary-stats span,
      .summary-stats strong {
        display: block;
      }
      .summary-stats span,
      .muted {
        color: var(--muted);
      }
      .star {
        padding: 2px 6px;
      }
      .error {
        color: var(--danger, #f88);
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
  private readonly api = inject(ApiService);
  private readonly context = inject(ApplicationContext);
  private readonly synchronization = inject(SynchronizationCoordinator);
  readonly recipe = input<ProfessionRecipe | null>(null);
  readonly reference = input<ProfessionReference | null>(null);
  readonly materials = input<RecipeMaterial[]>([]);
  readonly character = input<Character | null>(null);
  readonly materialsLoading = input(false);
  readonly materialsError = input<string | null>(null);
  readonly count = formatCount;
  readonly money = formatCurrency;
  readonly formatMissing = formatMissing;
  readonly dateTime = formatDateTime;
  readonly relativeTime = formatRelativeTime;
  readonly attribution = sourceAttribution;
  readonly output = recipeOutput;
  readonly referenceName = referenceName;
  readonly eligibility = eligibility;
  readonly fieldSources = fieldSources;
  readonly providerSources = providerSources;
  readonly markets = signal<Record<number, MarketItem | null>>({});
  readonly marketLoading = signal(false);
  readonly marketError = signal<string | null>(null);
  readonly catalogItem = signal<CatalogItem | null>(null);
  readonly catalogError = signal<string | null>(null);
  readonly watched = signal<number[]>([]);
  readonly watchLoading = signal(true);
  readonly watchPending = signal(false);
  readonly watchError = signal<string | null>(null);
  private watchRequest = 0;
  readonly resourceId = computed(() => {
    const reference = this.reference();
    if (
      !reference ||
      reference.subjectType !== 'gathering' ||
      !/^[1-9]\d*$/.test(reference.subjectKey)
    )
      return null;
    const id = Number(reference.subjectKey);
    return Number.isSafeInteger(id) ? id : null;
  });
  private readonly marketPublication = computed(() => {
    const market = this.context.market();
    const key = `${market.region}|${market.ruleset}|${market.faction}`;
    return (
      this.synchronization
        .workflows()
        .find((workflow) => workflow.workflow === 'current-market' && workflow.datasetKey === key)
        ?.publishedAt ?? null
    );
  });

  constructor() {
    this.loadWatchlist();
    effect((onCleanup) => {
      this.context.market();
      this.marketPublication();
      const resource = this.resourceId();
      const recipe = this.recipe();
      const ids =
        resource != null
          ? [resource]
          : recipe
            ? [
                ...new Set([
                  ...this.materials().map((material) => material.itemId),
                  ...(recipe.outputItemId == null ? [] : [recipe.outputItemId]),
                ]),
              ]
            : [];
      this.markets.set({});
      this.marketError.set(null);
      this.marketLoading.set(ids.length > 0);
      const subscription = from(ids)
        .pipe(
          mergeMap(
            (id) =>
              this.api.market(id).pipe(
                map((market) => ({ id, market, error: false })),
                catchError((error: unknown) =>
                  of({
                    id,
                    market: null,
                    error: !(
                      error instanceof HttpErrorResponse &&
                      error.status === 404 &&
                      error.error?.title === 'MARKET_UNAVAILABLE'
                    ),
                  }),
                ),
              ),
            4,
          ),
          toArray(),
        )
        .subscribe((results) => {
          this.marketLoading.set(false);
          this.markets.set(Object.fromEntries(results.map(({ id, market }) => [id, market])));
          if (results.some((result) => result.error))
            this.marketError.set('Some market snapshots could not be loaded.');
        });
      onCleanup(() => subscription.unsubscribe());
    });
    effect((onCleanup) => {
      const id = this.resourceId();
      this.catalogItem.set(null);
      this.catalogError.set(null);
      if (id == null) return;
      const subscription = this.api.item(id).subscribe({
        next: (item) => this.catalogItem.set(item),
        error: () => this.catalogError.set('Catalog item details could not be loaded.'),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  median(market: MarketItem | null | undefined): number | null {
    return market?.quantityWeightedMedianCopper ?? market?.medianCopper ?? null;
  }

  stockValue(itemId: number): number | null {
    const owned = this.owned(itemId);
    const price = this.median(this.markets()[itemId]);
    return owned == null || price == null ? null : owned * price;
  }

  crafts(): number | null {
    if (this.materialsLoading() || this.materialsError() || !this.materials().length) return null;
    const values = this.materials().map((material) => {
      const owned = this.owned(material.itemId);
      return owned == null || material.quantity == null || material.quantity <= 0
        ? null
        : Math.floor(owned / material.quantity);
    });
    if (values.includes(0)) return 0;
    return values.some((value) => value == null)
      ? null
      : Math.min(...values.filter((value): value is number => value != null));
  }

  recipeSnapshot(): string | null {
    const ids = [
      ...new Set([
        ...this.materials().map((material) => material.itemId),
        ...(this.recipe()?.outputItemId == null ? [] : [this.recipe()!.outputItemId!]),
      ]),
    ];
    if (!ids.length || ids.some((id) => !this.markets()[id]?.observedAt)) return null;
    return ids.map((id) => this.markets()[id]!.observedAt).sort()[0];
  }

  loadWatchlist(): void {
    const request = ++this.watchRequest;
    this.watchLoading.set(true);
    this.watchError.set(null);
    this.api.watchlist().subscribe({
      next: (entries) => {
        if (request !== this.watchRequest) return;
        this.watched.set(entries.map((entry) => entry.itemId));
        this.watchLoading.set(false);
        this.watchPending.set(false);
      },
      error: () => {
        if (request !== this.watchRequest) return;
        this.watchLoading.set(false);
        this.watchPending.set(false);
        this.watchError.set('Could not load the watchlist.');
      },
    });
  }

  isWatched(id: number): boolean {
    return this.watched().includes(id);
  }

  watchLabel(id: number, name: string): string {
    return `${this.isWatched(id) ? 'Remove' : 'Add'} ${name} ${this.isWatched(id) ? 'from' : 'to'} watchlist`;
  }

  toggleWatch(id: number): void {
    if (this.watchPending() || this.watchLoading() || this.watchError()) return;
    this.watchPending.set(true);
    const operation = this.isWatched(id) ? this.api.removeWatchlist(id) : this.api.addWatchlist(id);
    operation.subscribe({
      next: () => this.loadWatchlist(),
      error: () => {
        this.watchPending.set(false);
        this.watchError.set('The watchlist could not be updated.');
      },
    });
  }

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
