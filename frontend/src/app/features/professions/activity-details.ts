import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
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
  type PricingScenario,
  type ProfitabilityAmount,
  type ProfitabilityResponse,
  type ProviderSource,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { InventoryDrafts } from '../inventory/inventory-drafts';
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
  type DataSource,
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
  imports: [NgTemplateOutlet, RouterLink, SourceAttribution, FormsModule],
  template: `
    @if (recipe(); as item) {
      <h2>{{ formatMissing(item.name) }}</h2>
      <p>
        Required skill: {{ count(item.learnedSkill) }} · Output: {{ outputQuantity() }}
        {{ formatMissing(item.outputItemName) }}
      </p>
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
                  <td>{{ amountCount(materialResult(material.itemId)?.required) }}</td>
                  <td>
                    {{ amountCount(materialResult(material.itemId)?.owned) }}
                    @if (inventoryFreshness(material.itemId) === 'STALE') {
                      <span
                        class="warning"
                        title="Recorded inventory may be out of date."
                        aria-label="Inventory may be out of date"
                        >◷</span
                      >
                    } @else if (
                      inventoryFreshness(material.itemId) === 'UNKNOWN' &&
                      materialResult(material.itemId)?.owned?.value != null
                    ) {
                      <span
                        class="warning"
                        title="Inventory update time is unknown."
                        aria-label="Inventory update time unknown"
                        >◷</span
                      >
                    }
                  </td>
                  <td>
                    <span [class]="neededClass(material)">{{
                      amountCount(materialResult(material.itemId)?.additionalNeeded)
                    }}</span>
                  </td>
                  <td>{{ money(materialMarket(material.itemId)?.unitCopper) }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
      <h3>Crafting economics</h3>
      <div class="controls">
        <label
          >Crafts
          <input
            type="number"
            min="1"
            step="1"
            [ngModel]="batches()"
            (ngModelChange)="setBatches($event)"
        /></label>
        <label
          >Prices
          <select [ngModel]="scenario()" (ngModelChange)="scenario.set($event)">
            <option value="LOWEST_ASK">Lowest ask</option>
            <option value="QUANTITY_WEIGHTED_MEDIAN">Quantity-weighted median</option>
          </select></label
        >
      </div>
      @if (batchInvalid()) {
        <p class="error" role="alert">Enter a positive whole number of crafts.</p>
      } @else if (profitabilityLoading()) {
        <p role="status">Calculating economics…</p>
      } @else if (profitabilityError()) {
        <p class="error" role="alert">
          {{ profitabilityError() }}
          <button type="button" (click)="retryProfitability()">Retry</button>
        </p>
      } @else if (profitability()?.availability === 'UNAVAILABLE') {
        <p class="muted">Calculation unavailable: {{ reasons(profitability()?.reasons) }}</p>
      }
      @if (profitability()?.warnings?.includes('MARKET_STALE')) {
        <p class="warning">Market data is stale; estimates are indicative.</p>
      }
      @if (profitability()?.warnings?.includes('MARKET_OBSERVATION_TIME_UNKNOWN')) {
        <p class="warning">Some market observation times are unknown.</p>
      }
      @if (profitability()?.warnings?.includes('INVENTORY_STALE')) {
        <p class="warning">Some recorded inventory may be out of date.</p>
      }
      @if (profitability(); as estimate) {
        <p class="muted">
          Estimated {{ estimate.policy.saleCutPercent }}% auction cut; rounding is provisional.
          Deposit losses {{ estimate.policy.depositLossesIncluded ? 'included' : 'excluded' }}.
          Prices do not guarantee purchases or sales.
        </p>
      }
      <div class="summary-stats">
        <div>
          <span>Material value</span
          ><strong
            [title]="reasons(profitability()?.calculation?.totalMaterialMarketValue?.reasons)"
            >{{ amountMoney(profitability()?.calculation?.totalMaterialMarketValue) }}</strong
          >
        </div>
        <div>
          <span>Output value</span
          ><strong [title]="reasons(profitability()?.calculation?.grossOutputValue?.reasons)">{{
            amountMoney(profitability()?.calculation?.grossOutputValue)
          }}</strong>
        </div>
        <div>
          <span>Estimated auction fee</span
          ><strong [title]="reasons(profitability()?.calculation?.auctionFee?.reasons)">{{
            amountMoney(profitability()?.calculation?.auctionFee)
          }}</strong>
        </div>
        <div>
          <span>Cash required</span
          ><strong
            [title]="reasons(profitability()?.calculation?.inventoryCashRequired?.reasons)"
            >{{ amountMoney(profitability()?.calculation?.inventoryCashRequired) }}</strong
          >
        </div>
        <div>
          <span>Estimated net sale proceeds</span
          ><strong [title]="reasons(profitability()?.calculation?.netSaleProceeds?.reasons)">{{
            amountMoney(profitability()?.calculation?.netSaleProceeds)
          }}</strong>
        </div>
        <div>
          <span>Estimated economic profit</span
          ><strong
            [class]="profitClass()"
            [title]="reasons(profitability()?.calculation?.economicProfit?.reasons)"
            >{{ amountMoney(profitability()?.calculation?.economicProfit) }}</strong
          >
        </div>
      </div>
      @if (unavailableReasons().length) {
        <p class="muted">Unavailable: {{ reasons(unavailableReasons()) }}</p>
      }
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
        <section class="detail-section">
          <h3>Economics</h3>
          <div class="detail-economics">
            <div>
              <span>Buy-all acquisition cost</span>
              <strong
                [title]="reasons(profitability()?.calculation?.buyAllAcquisitionCost?.reasons)"
                >{{ amountMoney(profitability()?.calculation?.buyAllAcquisitionCost) }}</strong
              >
            </div>
            <div>
              <span>Owned-material opportunity cost</span>
              <strong
                [title]="reasons(profitability()?.calculation?.ownedOpportunityCost?.reasons)"
                >{{ amountMoney(profitability()?.calculation?.ownedOpportunityCost) }}</strong
              >
            </div>
          </div>
          @if (profitability(); as estimate) {
            <p class="muted">
              {{ estimate.policy.saleCutPercent }}% sale cut · Rounded down per output item across
              the batch (provisional) · Deposit losses
              {{ estimate.policy.depositLossesIncluded ? 'included' : 'excluded' }}. Separate
              listings may differ; snapshot prices do not guarantee purchases or sales.
            </p>
          }
        </section>
        <section class="detail-section">
          <h3>Recipe difficulty</h3>
          <p class="muted">Provider-reported skill thresholds; gameplay verification is pending.</p>
          <div class="difficulty">
            <div>
              <span>Orange</span><strong class="orange">{{ count(item.skillOrange) }}</strong>
            </div>
            <div>
              <span>Yellow</span><strong class="yellow">{{ count(item.skillYellow) }}</strong>
            </div>
            <div>
              <span>Green</span><strong class="green">{{ count(item.skillGreen) }}</strong>
            </div>
            <div>
              <span>Gray</span><strong class="gray">{{ count(item.skillGrey) }}</strong>
            </div>
          </div>
          @for (note of referenceNotes(); track note) {
            <p class="warning">{{ note }}</p>
          }
        </section>
        <section class="detail-section">
          <h3>Market data</h3>
          <div class="market-row">
            <span>Market</span>
            <span>
              @if (profitability(); as estimate) {
                {{ estimate.marketScope.region }} · {{ estimate.marketScope.ruleset }} ·
                {{ estimate.marketScope.faction }}
              } @else {
                --
              }
            </span>
          </div>
          <div class="market-row">
            <span>Oldest observation</span>
            <span [class.warning]="marketFreshness().startsWith('Stale')"
              >{{ dateTime(recipeSnapshot()) }} · {{ marketFreshness() }}</span
            >
          </div>
          @if (profitability()?.mappingCoverage; as coverage) {
            <div class="market-row">
              <span>Mapping coverage</span>
              <span>{{ mappingPercentage() }}</span>
            </div>
            <p class="muted">
              {{ count(coverage.mappedItems) }} mapped of {{ count(coverage.totalItems) }} items ·
              {{ count(coverage.unresolvedItems) }} unresolved.
              @if (!coverage.sourceComplete) {
                Source coverage is incomplete.
              }
              @if (!coverage.mappingComplete) {
                Mapping is incomplete.
              }
            </p>
          } @else {
            <p class="muted">Mapping coverage unknown.</p>
          }
        </section>
        <section class="detail-section">
          <app-source-attribution
            label="Sources:"
            [sources]="recipeSources()"
            [providerSources]="recipeProviderSources()"
          />
          @if (recipeSources().includes('tk')) {
            <p class="muted">
              TK data is derived from Blizzard data; TK is not affiliated with or endorsed by
              Blizzard.
            </p>
          }
        </section>
        <details class="technical">
          <summary>Technical provenance</summary>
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
            <time
              [attr.datetime]="item.outputItemRetrievedAt"
              [title]="item.outputItemRetrievedAt"
              >{{ dateTime(item.outputItemRetrievedAt) }}</time
            >
          </p>
          <ng-container *ngTemplateOutlet="fields; context: { $implicit: item.effectiveFields }" />
          @if (item.outputItemId != null) {
            <ng-container
              *ngTemplateOutlet="
                marketDetails;
                context: { $implicit: outputMarket(item.outputItemId) }
              "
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
              *ngTemplateOutlet="
                marketDetails;
                context: { $implicit: materialMarket(material.itemId) }
              "
            />
          }
        </details>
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
            <span>Quantity-weighted median asking price</span
            ><strong>{{ money(median(markets()[itemId])) }}</strong>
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
      .warning {
        color: #c9a76b;
      }
      .controls {
        display: flex;
        flex-wrap: wrap;
        gap: 8px 16px;
        font-size: 12px;
      }
      .controls input {
        width: 70px;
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
      .detail-section {
        border-bottom: 1px solid var(--border);
        padding: 8px 0;
        font-size: 12px;
      }
      .detail-economics,
      .difficulty {
        display: grid;
        gap: 8px;
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
      .difficulty {
        grid-template-columns: repeat(4, minmax(0, 1fr));
      }
      .detail-economics span,
      .detail-economics strong,
      .difficulty span,
      .difficulty strong {
        display: block;
      }
      .market-row {
        display: flex;
        flex-wrap: wrap;
        justify-content: space-between;
        gap: 4px 12px;
        margin: 5px 0;
      }
      .orange {
        color: #d7a262;
      }
      .yellow {
        color: #c9bd70;
      }
      .green {
        color: #8fb89a;
      }
      .gray {
        color: #929292;
      }
      .technical {
        font-size: 12px;
      }
    `,
  ],
})
export class ActivityDetails {
  private readonly api = inject(ApiService);
  private readonly context = inject(ApplicationContext);
  private readonly synchronization = inject(SynchronizationCoordinator);
  private readonly drafts = inject(InventoryDrafts);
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
  readonly scenario = signal<PricingScenario>('LOWEST_ASK');
  readonly batches = signal<number | null>(1);
  readonly profitability = signal<ProfitabilityResponse | null>(null);
  readonly profitabilityLoading = signal(false);
  readonly profitabilityError = signal<string | null>(null);
  private readonly retryVersion = signal(0);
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
      const recipeId = this.recipe()?.id;
      const characterId = this.context.characterId();
      const inventoryVersion = this.drafts.savedVersionFor(characterId);
      const interval = String(this.context.inventoryFreshnessInterval());
      const scenario = this.scenario();
      const batches = this.batches();
      const publication = this.marketPublication();
      const retry = this.retryVersion();
      this.profitability.set(null);
      this.profitabilityError.set(null);
      this.profitabilityLoading.set(false);
      if (!recipeId || batches == null || !Number.isSafeInteger(batches) || batches < 1) return;
      this.profitabilityLoading.set(true);
      const current = () =>
        this.recipe()?.id === recipeId &&
        this.context.characterId() === characterId &&
        this.drafts.savedVersionFor(characterId) === inventoryVersion &&
        String(this.context.inventoryFreshnessInterval()) === interval &&
        this.scenario() === scenario &&
        this.batches() === batches &&
        this.marketPublication() === publication &&
        this.retryVersion() === retry;
      const subscription = this.api
        .profitability(recipeId, batches, scenario, characterId, interval)
        .subscribe({
          next: (value) => {
            if (!current()) return;
            this.profitability.set(value);
            this.profitabilityLoading.set(false);
          },
          error: () => {
            if (!current()) return;
            this.profitabilityLoading.set(false);
            this.profitabilityError.set('Economics could not be calculated.');
          },
        });
      onCleanup(() => subscription.unsubscribe());
    });
    effect((onCleanup) => {
      this.context.market();
      this.marketPublication();
      const resource = this.resourceId();
      const ids = resource != null ? [resource] : [];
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
    return market?.quantityWeightedMedianCopper ?? null;
  }

  setBatches(value: number | null): void {
    this.batches.set(value);
  }

  batchInvalid(): boolean {
    const value = this.batches();
    return value == null || !Number.isSafeInteger(value) || value < 1;
  }

  retryProfitability(): void {
    this.retryVersion.update((value) => value + 1);
  }

  materialResult(itemId: number) {
    return this.profitability()?.calculation?.materials.find((item) => item.itemId === itemId);
  }

  materialMarket(itemId: number) {
    return this.profitability()?.materials.find((item) => item.itemId === itemId)?.market;
  }

  outputMarket(itemId: number) {
    return this.profitability()?.outputs.find((item) => item.itemId === itemId)?.market;
  }

  inventoryFreshness(itemId: number) {
    return this.profitability()?.materials.find((item) => item.itemId === itemId)?.inventory
      .freshness;
  }

  amountCount(amount: ProfitabilityAmount | null | undefined): string {
    return amount?.value == null
      ? '--'
      : new Intl.NumberFormat('en-US').format(BigInt(amount.value));
  }

  amountMoney(amount: ProfitabilityAmount | null | undefined): string {
    if (amount?.value == null) return '--';
    const value = BigInt(amount.value);
    if (value === 0n) return '0c';
    const abs = value < 0n ? -value : value;
    const parts = [
      abs / 10000n ? `${abs / 10000n}g` : '',
      (abs % 10000n) / 100n ? `${(abs % 10000n) / 100n}s` : '',
      abs % 100n ? `${abs % 100n}c` : '',
    ].filter(Boolean);
    return `${value < 0n ? '-' : ''}${parts.join(' ')}`;
  }

  outputQuantity(): string {
    const output = this.profitability()?.calculation?.outputs[0];
    return this.amountCount(output?.quantity);
  }

  profitClass(): string {
    const value = this.profitability()?.calculation?.economicProfit.value;
    if (value == null) return 'unknown';
    return BigInt(value) > 0n ? 'sufficient' : BigInt(value) < 0n ? 'shortage' : '';
  }

  unavailableReasons(): string[] {
    const calculation = this.profitability()?.calculation;
    if (!calculation) return [];
    return [
      ...new Set(
        [
          calculation.totalMaterialMarketValue,
          calculation.grossOutputValue,
          calculation.auctionFee,
          calculation.inventoryCashRequired,
          calculation.netSaleProceeds,
          calculation.economicProfit,
        ].flatMap((amount) => amount.reasons),
      ),
    ];
  }

  reasons(reasons: string[] | null | undefined): string {
    const labels: Record<string, string> = {
      INVENTORY_QUANTITY_UNKNOWN: 'inventory quantity unknown',
      MARKET_PRICE_UNKNOWN: 'market price unavailable or unmapped',
      MATERIAL_REFERENCE_INCOMPLETE: 'material reference incomplete',
      REFERENCE_QUANTITY_UNKNOWN: 'reference quantity unknown',
      OUTPUT_REFERENCE_UNKNOWN: 'output reference unknown',
      RECIPE_OR_ACTIVITY_UNSUPPORTED: 'recipe or activity unsupported',
    };
    return (reasons ?? [])
      .map((reason) => labels[reason] ?? reason.replaceAll('_', ' ').toLowerCase())
      .join(', ');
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
    const data = this.profitability();
    if (!data) return null;
    const markets = [...data.materials, ...data.outputs].map((item) => item.market);
    if (
      !data.materials.length ||
      !data.outputs.length ||
      markets.some((market) => !market.observedAt)
    )
      return null;
    return markets.map((market) => market.observedAt!).sort()[0];
  }

  marketFreshness(): string {
    const data = this.profitability();
    if (!data) return 'Unknown';
    const markets = [...data.materials, ...data.outputs].map((item) => item.market);
    if (!markets.length) return 'Unknown';
    const stale = markets.some((market) => market.freshness === 'STALE');
    const unknown =
      !data.materials.length ||
      !data.outputs.length ||
      markets.some(
        (market) => !market.observedAt || !['FRESH', 'STALE'].includes(market.freshness),
      );
    if (stale && unknown) return 'Stale; indicative; some observation times or freshness unknown';
    if (stale) return 'Stale; indicative';
    return unknown ? 'Unknown' : 'Fresh';
  }

  mappingPercentage(): string {
    const coverage = this.profitability()?.mappingCoverage;
    if (!coverage || coverage.totalItems <= 0) return '--';
    return `${((coverage.mappedItems / coverage.totalItems) * 100).toFixed(1)}%`;
  }

  referenceNotes(): string[] {
    const recipe = this.recipe();
    if (!recipe) return [];
    const labels: Record<string, string> = {
      name: 'Recipe name',
      learnedSkill: 'Required skill',
      outputQuantity: 'Output quantity',
      outputItemId: 'Output item',
      quantity: 'Material quantity',
    };
    const records = [
      { name: '', fields: recipe.effectiveFields },
      ...this.materials().map((material) => ({
        name: material.name,
        fields: material.effectiveFields,
      })),
    ];
    const notes: string[] = [];
    for (const record of records) {
      for (const [name, field] of Object.entries(record.fields)) {
        const label = `${record.name ? `${record.name} — ` : ''}${labels[name] ?? name.replace(/([A-Z])/g, ' $1').toLowerCase()}`;
        const statuses: string[] = [];
        if (field.precedence === 'MANUAL') statuses.push('manual correction applied');
        else if (field.precedence === 'MANUAL_ASSERTION_GAP_FILL')
          statuses.push('manual assertion applied');
        if (
          new Set(
            field.sources
              .filter((source) => source.value !== null && source.value !== undefined)
              .map((source) => JSON.stringify(source.value)),
          ).size > 1
        )
          statuses.push('conflicting source observations');
        if (field.unresolved) statuses.push('unresolved');
        else if (
          field.effectiveValue === null ||
          field.effectiveValue === undefined ||
          field.effectiveValue === '' ||
          field.effectiveValue === 'UNKNOWN'
        )
          statuses.push('missing');
        if (statuses.length) notes.push(`${label}: ${statuses.join('; ')}.`);
      }
    }
    const needsVerification = (status: string | null) =>
      status === 'UNVERIFIED' || status === 'PROVIDER_REPORTED';
    if (
      needsVerification(recipe.verificationStatus) ||
      this.materials().some((material) => needsVerification(material.verificationStatus)) ||
      records.some((record) =>
        Object.values(record.fields).some((field) => needsVerification(field.verificationStatus)),
      )
    )
      notes.push('Some reference values are provider-reported or unverified.');
    return notes;
  }

  recipeSources(): DataSource[] {
    const recipe = this.recipe();
    if (!recipe) return [];
    const fields = [
      ...Object.values(recipe.effectiveFields),
      ...this.materials().flatMap((material) => Object.values(material.effectiveFields)),
    ];
    const markets = this.profitability();
    return [
      ...new Set([
        ...sourceAttribution(recipe.sourceProvider, recipe.provenance),
        ...sourceAttribution(recipe.outputItemSourceProvider),
        ...this.materials().flatMap((material) =>
          sourceAttribution(material.itemSourceProvider, material.provenance),
        ),
        ...fields.flatMap((field) => fieldSources(field)),
        ...[...(markets?.materials ?? []), ...(markets?.outputs ?? [])].flatMap((item) =>
          sourceAttribution(null, item.market.provenance),
        ),
      ]),
    ];
  }

  recipeProviderSources(): ProviderSource[] {
    const recipe = this.recipe();
    if (!recipe) return [];
    const fields = [
      ...Object.values(recipe.effectiveFields),
      ...this.materials().flatMap((material) => Object.values(material.effectiveFields)),
    ];
    const sources = [
      ...(recipe.sources ?? []),
      ...this.materials().flatMap((material) => material.sources ?? []),
      ...fields.flatMap((field) => providerSources(field)),
    ];
    return [...new Map(sources.map((source) => [`${source.key}|${source.url}`, source])).values()];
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
    const needed = this.materialResult(material.itemId)?.additionalNeeded.value;
    return needed == null ? 'unknown' : needed === '0' ? 'sufficient' : 'shortage';
  }

  entries(fields: Record<string, EffectiveReferenceField>) {
    return Object.entries(fields).map(([name, value]) => ({ name, value }));
  }
}
