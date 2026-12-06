import { Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiService } from '../../core/api.service';
import {
  type Character,
  type CraftingOpportunity,
  type HistoricalProfitabilityPeriod,
  type HistoricalMarketPricePeriod,
  type AcquisitionResponse,
  type OpportunitiesResponse,
  type OpportunityAcquisition,
  type PricingScenario,
  type ProfessionRecipe,
  type RecipeMaterial,
  type GatheringOpportunity,
  type OpportunityEligibilityFilter,
  type SellVersusProcessResponse,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { InventoryDrafts } from '../inventory/inventory-drafts';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import {
  formatCount,
  formatCurrency,
  formatDateTime,
  formatMissing,
} from '../../shared/formatting';
import { ActivityDetails, formatEconomicAmount } from '../professions/activity-details';
import { workspaces } from '../../core/workspaces';

type OpportunityView = 'CRAFTING' | 'GATHERING';
type CraftSort = 'RANK' | 'PROFIT' | 'CASH' | 'HISTORICAL_PROFIT' | 'HISTORICAL_CONSISTENCY';
type GatheringSort = 'CURRENT' | 'HISTORICAL' | 'PRICE_CHANGE';

@Component({
  selector: 'app-opportunities-page',
  imports: [FormsModule, RouterLink, ActivityDetails],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p class="muted">
      Price estimates are not guaranteed transactions. Acquisition feasibility is separate from
      whether this character can execute an activity; each row is evaluated independently.
    </p>

    <div class="tabs" role="group" aria-label="Opportunity category">
      <button
        type="button"
        [class.primary]="view() === 'CRAFTING'"
        [attr.aria-pressed]="view() === 'CRAFTING'"
        (click)="view.set('CRAFTING')"
      >
        Crafting
      </button>
      <button
        type="button"
        [class.primary]="view() === 'GATHERING'"
        [attr.aria-pressed]="view() === 'GATHERING'"
        (click)="view.set('GATHERING')"
      >
        Gathering
      </button>
    </div>

    <section class="panel controls" aria-label="Opportunity filters">
      <label>
        Profession
        <select
          aria-label="Profession filter"
          [ngModel]="professionFilter()"
          (ngModelChange)="professionFilter.set($event)"
        >
          <option value="">All professions</option>
          @for (profession of professions(); track profession) {
            <option [value]="profession">{{ profession }}</option>
          }
        </select>
      </label>
      <label>
        Prices
        <select
          aria-label="Pricing scenario"
          [ngModel]="scenario()"
          (ngModelChange)="scenario.set($event)"
        >
          <option value="LOWEST_ASK">Lowest ask</option>
          <option value="QUANTITY_WEIGHTED_MEDIAN">Quantity-weighted median</option>
        </select>
      </label>
      <label>
        Character eligibility
        <select
          aria-label="Character eligibility filter"
          [ngModel]="eligibilityFilter()"
          (ngModelChange)="eligibilityFilter.set($event)"
        >
          <option value="AVAILABLE">Available now</option>
          <option value="POTENTIAL">Potential opportunities</option>
          <option value="ALL">All opportunities</option>
        </select>
      </label>
      @if (view() === 'CRAFTING') {
        <label class="checkbox">
          <input
            type="checkbox"
            aria-label="Uses owned materials"
            [disabled]="!context.characterId()"
            [ngModel]="ownedMaterialsOnly()"
            (ngModelChange)="ownedMaterialsOnly.set($event)"
          />
          Uses owned materials
        </label>
      }
    </section>

    @if (characterLoading()) {
      <p role="status">Loading selected character inventory…</p>
    } @else if (characterError()) {
      <p class="warning" role="alert">
        {{ characterError() }}
        <button type="button" (click)="reloadCharacter()">Retry character data</button>
      </p>
    } @else if (!context.characterId()) {
      <p class="notice">
        No character is selected. Available now excludes activities whose skill requirements cannot
        be verified. Select a character or use Potential opportunities or All opportunities to
        explore unresolved activities.
      </p>
    }

    @if (response(); as data) {
      @if (data.candidateLimitReached || data.resultsTruncated) {
        <p class="warning" role="status">
          This is a partial ranking. Deterministic candidate, acquisition, or result limits may
          exclude more-profitable activities; sorting below only reorders returned rows.
        </p>
      }
      @if (!data.acquisitionEvaluationComplete) {
        <p class="warning" role="status">
          Acquisition alternatives were not evaluated for every candidate. Each row identifies
          whether its alternatives were evaluated.
        </p>
      }
      @if (data.ownedMaterialsOnly && !data.ownedMaterialSearchComplete) {
        <p class="warning" role="status">
          Owned-material search is incomplete; intermediate acquisition paths or candidates beyond
          the evaluation limits may be missing.
        </p>
      }
      @if (data.warnings.includes('MARKET_STALE')) {
        <p class="warning" role="status">Market data is stale; estimates are indicative.</p>
      }
      @if (data.warnings.includes('MARKET_OBSERVATION_TIME_UNKNOWN')) {
        <p class="warning" role="status">Some market observation times are unknown.</p>
      }
      @if (data.mappingCoverage && !data.mappingCoverage.mappingComplete) {
        <p class="warning" role="status">
          Market mapping is incomplete: {{ count(data.mappingCoverage.mappedItems) }} mapped of
          {{ count(data.mappingCoverage.totalItems) }} items;
          {{ count(data.mappingCoverage.unresolvedItems) }} unresolved.
        </p>
      }
      @if (data.mappingCoverage && !data.mappingCoverage.sourceComplete) {
        <p class="warning" role="status">Market source coverage is incomplete.</p>
      }
      @if (data.limitations.length || data.warnings.length) {
        <details class="panel limitations">
          <summary>Data limitations and freshness</summary>
          @if (data.limitations.length) {
            <p>Limitations: {{ describeCodes(data.limitations) }}</p>
          }
          @if (data.warnings.length) {
            <p>Warnings: {{ describeCodes(data.warnings) }}</p>
          }
        </details>
      }
    }

    @if (loading()) {
      <p role="status">Loading opportunities…</p>
    } @else if (error()) {
      <p class="panel error" role="alert">
        {{ error() }}
        <button type="button" (click)="retry()">Retry opportunities</button>
      </p>
    } @else if (response(); as data) {
      <div class="workspace-grid">
        <section class="panel ranking-panel" [hidden]="view() !== 'CRAFTING'">
          <div class="panel-heading">
            <h2>Crafting</h2>
            <label>
              <span class="sr-only">Crafting sort</span>
              <select
                aria-label="Crafting sort"
                [ngModel]="craftSort()"
                (ngModelChange)="setSort($event)"
              >
                <option value="RANK">Current ranking</option>
                <option value="PROFIT">Estimated profit</option>
                <option value="CASH">Cash required</option>
                <option value="HISTORICAL_PROFIT">30-day median profit</option>
                <option value="HISTORICAL_CONSISTENCY">30-day consistency</option>
              </select>
            </label>
          </div>
          @if (data.crafting.length === 0) {
            <p>No crafting opportunities match the current filters.</p>
          } @else {
            <div class="table-scroll">
              <table aria-label="Crafting opportunities">
                <thead>
                  <tr>
                    <th scope="col">Activity</th>
                    <th
                      scope="col"
                      [attr.aria-sort]="craftSort() === 'PROFIT' ? sortAria() : 'none'"
                    >
                      <button type="button" class="sort-button" (click)="setSort('PROFIT')">
                        Estimated profit / craft
                      </button>
                    </th>
                    <th
                      scope="col"
                      [attr.aria-sort]="craftSort() === 'HISTORICAL_PROFIT' ? sortAria() : 'none'"
                    >
                      <button
                        type="button"
                        class="sort-button"
                        (click)="setSort('HISTORICAL_PROFIT')"
                      >
                        Typical profit (30d)
                      </button>
                    </th>
                    <th
                      scope="col"
                      [attr.aria-sort]="
                        craftSort() === 'HISTORICAL_CONSISTENCY' ? sortAria() : 'none'
                      "
                    >
                      <button
                        type="button"
                        class="sort-button"
                        (click)="setSort('HISTORICAL_CONSISTENCY')"
                      >
                        Profitable periods (30d)
                      </button>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (activity of rankedCrafting(); track activity.recipeId) {
                    <tr [class.selected-row]="selectedCrafting()?.recipeId === activity.recipeId">
                      <th scope="row">
                        <button
                          type="button"
                          class="row-select"
                          [attr.aria-pressed]="selectedCrafting()?.recipeId === activity.recipeId"
                          (click)="selectCrafting(activity)"
                        >
                          {{ missing(activity.name) }}
                        </button>
                        <small class="secondary">{{ activity.profession }}</small>
                        <small [class]="statusClass(activity.eligibility)">
                          {{ craftingEligibilityLabel(activity) }} ·
                          {{ executionLabel(activity.executionStatus) }}
                        </small>
                        @if (craftingFreshness(activity) !== 'Fresh') {
                          <small [class]="freshnessClass(craftingFreshness(activity))">
                            Market {{ craftingFreshness(activity).toLocaleLowerCase() }}
                          </small>
                        }
                      </th>
                      <td
                        [class.incomplete]="activity.economicProfitPerCraft?.value == null"
                        [title]="describeCodes(activity.economicProfitPerCraft?.reasons ?? [])"
                      >
                        {{
                          activity.economicProfitPerCraft?.value == null
                            ? 'Incomplete estimate'
                            : economicAmount(activity.economicProfitPerCraft)
                        }}
                      </td>
                      <td
                        [class.incomplete]="
                          activity.historicalProfitability.thirtyDay.medianProfitPerCraft.value ==
                          null
                        "
                        [title]="
                          historicalCoverageLabel(activity.historicalProfitability.thirtyDay)
                        "
                      >
                        {{
                          economicAmount(
                            activity.historicalProfitability.thirtyDay.medianProfitPerCraft
                          )
                        }}
                        @if (!activity.historicalProfitability.thirtyDay.sufficientCoverage) {
                          <small class="coverage-warning">Limited</small>
                        }
                      </td>
                      <td
                        [class.incomplete]="
                          activity.historicalProfitability.thirtyDay.positiveProfitPeriodPercent ==
                          null
                        "
                        [title]="
                          historicalCoverageLabel(activity.historicalProfitability.thirtyDay)
                        "
                      >
                        {{
                          percentage(
                            activity.historicalProfitability.thirtyDay.positiveProfitPeriodPercent
                          )
                        }}
                        @if (!activity.historicalProfitability.thirtyDay.sufficientCoverage) {
                          <small class="coverage-warning">Limited</small>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <p class="muted table-note">
              {{ data.crafting.length }} activities · Historical margins use direct materials;
              limited coverage is not a dependable baseline.
            </p>
          }
        </section>

        <section class="panel ranking-panel" [hidden]="view() !== 'GATHERING'">
          <div class="panel-heading">
            <h2>Gathering</h2>
            <label>
              <span class="sr-only">Gathering sort</span>
              <select
                aria-label="Gathering sort"
                [ngModel]="gatheringSort()"
                (ngModelChange)="setGatheringSort($event)"
              >
                <option value="CURRENT">Current market value</option>
                <option value="HISTORICAL">Typical value (30d)</option>
                <option value="PRICE_CHANGE">Current vs history</option>
              </select>
            </label>
          </div>
          @if (data.gathering.length === 0) {
            <p>No gathering opportunities match the current filters.</p>
          } @else {
            <div class="table-scroll">
              <table aria-label="Gathering opportunities">
                <thead>
                  <tr>
                    <th scope="col">Resource</th>
                    <th scope="col">Current value / unit</th>
                    <th scope="col">Typical value (30d)</th>
                    <th scope="col">Current vs history</th>
                  </tr>
                </thead>
                <tbody>
                  @for (
                    activity of rankedGathering();
                    track activity.profession + ':' + activity.itemId
                  ) {
                    <tr [class.selected-row]="selectedGatheringKey() === gatheringKey(activity)">
                      <th scope="row">
                        <button
                          type="button"
                          class="row-select"
                          [attr.aria-pressed]="selectedGatheringKey() === gatheringKey(activity)"
                          (click)="selectGathering(activity)"
                        >
                          {{ missing(activity.name) }}
                        </button>
                        <small class="secondary">{{ activity.profession }}</small>
                        <small [class]="statusClass(activity.eligibility)">
                          {{ gatheringEligibilityLabel(activity) }}
                        </small>
                        @if (activity.marketPrice.freshness !== 'FRESH') {
                          <small [class]="freshnessClass(activity.marketPrice.freshness)">
                            Market
                            {{ freshnessLabel(activity.marketPrice.freshness).toLowerCase() }}
                          </small>
                        }
                      </th>
                      <td
                        [class.incomplete]="activity.marketPrice.unitCopper == null"
                        [title]="activity.marketPrice.availability"
                      >
                        {{
                          activity.marketPrice.unitCopper == null
                            ? 'Incomplete estimate'
                            : currency(activity.marketPrice.unitCopper)
                        }}
                      </td>
                      <td
                        [class.incomplete]="
                          activity.historicalMarketPrice.thirtyDay.medianHistoricalPriceCopper
                            .value == null
                        "
                        [title]="priceCoverageLabel(activity.historicalMarketPrice.thirtyDay)"
                      >
                        {{
                          economicAmount(
                            activity.historicalMarketPrice.thirtyDay.medianHistoricalPriceCopper
                          )
                        }}
                        @if (!activity.historicalMarketPrice.thirtyDay.sufficientCoverage) {
                          <small class="coverage-warning">Limited</small>
                        }
                      </td>
                      <td
                        [class.incomplete]="
                          activity.historicalMarketPrice.thirtyDay
                            .currentPriceVsHistoricalPercent == null
                        "
                        [title]="priceCoverageLabel(activity.historicalMarketPrice.thirtyDay)"
                      >
                        {{
                          priceChange(
                            activity.historicalMarketPrice.thirtyDay.currentPriceVsHistoricalPercent
                          )
                        }}
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <p class="muted table-note">
              {{ data.gathering.length }} resources · Historical prices do not imply gathering
              rates, sale probability, or gold per hour.
            </p>
          }
        </section>

        <section class="panel detail-panel" aria-label="Selected opportunity details">
          @if (view() === 'CRAFTING' && selectedCrafting(); as activity) {
            <div class="context-links">
              <a
                routerLink="/professions"
                [queryParams]="{ profession: activity.profession, recipeId: activity.recipeId }"
                >View recipe in Professions</a
              >
            </div>
            <p class="muted">
              Material acquisition: {{ acquisitionLabel(activity) }}. This describes feasible input
              paths, not character execution eligibility.
            </p>
            <app-activity-details
              [recipe]="selectedRecipe()"
              [materials]="selectedMaterials()"
              [character]="character()"
              [externalEconomics]="selectedEconomics()"
              [opportunityEligibilityStatus]="activity.eligibility"
              [opportunityEligibilityReasons]="activity.eligibilityReasons"
              [opportunityExecutionStatus]="activity.executionStatus"
              [acquisitionEvaluationStatus]="activity.acquisitionEvaluationStatus"
            />
            <section class="sell-process-details" aria-label="Sell versus process comparison">
              <h3>Sell inputs or process?</h3>
              <p class="muted">
                Compares estimated proceeds for the selected pricing scenario. It does not predict
                whether or when any listing will sell.
              </p>
              <label>
                Craft quantity
                <input
                  type="number"
                  min="1"
                  step="1"
                  [ngModel]="comparisonBatches()"
                  (ngModelChange)="setComparisonBatches($event)"
                />
              </label>
              @if (sellProcessLoading()) {
                <p role="status">Calculating comparison…</p>
              } @else if (sellProcessError()) {
                <p class="warning" role="alert">{{ sellProcessError() }}</p>
              } @else if (sellProcess(); as comparisonData) {
                @if (comparisonData.comparison; as comparison) {
                  @if (!comparisonData.skillRequirementsMet) {
                    <p class="warning">
                      This character's skill requirements are not verified as met; processing values
                      are hypothetical.
                    </p>
                  }
                  <div class="comparison-grid">
                    <article>
                      <h4>Sell required inputs</h4>
                      <dl>
                        <div>
                          <dt>Per craft</dt>
                          <dd>{{ economicAmount(comparison.sellingInputs.perCraft) }}</dd>
                        </div>
                        <div>
                          <dt>{{ count(comparisonBatches()) }} crafts</dt>
                          <dd>{{ economicAmount(comparison.sellingInputs.requestedCrafts) }}</dd>
                        </div>
                        <div>
                          <dt>All owned inputs</dt>
                          <dd>{{ economicAmount(comparison.sellingInputs.ownedStock) }}</dd>
                        </div>
                      </dl>
                    </article>
                    <article>
                      <h4>Process and sell outputs</h4>
                      <dl>
                        <div>
                          <dt>Per craft</dt>
                          <dd>{{ economicAmount(comparison.processingOutputs.perCraft) }}</dd>
                        </div>
                        <div>
                          <dt>{{ count(comparisonBatches()) }} crafts</dt>
                          <dd>
                            {{ economicAmount(comparison.processingOutputs.requestedCrafts) }}
                          </dd>
                        </div>
                        <div>
                          <dt>Owned stock, including saleable leftovers</dt>
                          <dd>{{ economicAmount(comparison.processingOutputs.ownedStock) }}</dd>
                        </div>
                      </dl>
                    </article>
                  </div>
                  <dl class="processing-advantage">
                    <div>
                      <dt>Additional proceeds per craft</dt>
                      <dd>{{ economicAmount(comparison.processingAdvantagePerCraft) }}</dd>
                    </div>
                    <div>
                      <dt>Additional proceeds for selected quantity</dt>
                      <dd>{{ economicAmount(comparison.processingAdvantageRequested) }}</dd>
                    </div>
                    <div>
                      <dt>Additional proceeds from owned stock</dt>
                      <dd>{{ economicAmount(comparison.processingAdvantageOwnedStock) }}</dd>
                    </div>
                  </dl>
                  <details class="methodology">
                    <summary>Fee and listing assumptions</summary>
                    <p class="muted">
                      Primary estimates apply the
                      {{ comparisonData.direct.policy.saleCutPercent }}% auction fee with per-unit
                      floor rounding. Listing each item as one stack instead gives
                      {{ economicAmount(comparison.singleStackProcessingAdvantageRequested) }}
                      additional proceeds for the selected quantity and
                      {{ economicAmount(comparison.singleStackProcessingAdvantageOwnedStock) }}
                      for owned stock. Deposits, sale probability, and realized profits are not
                      estimated.
                    </p>
                  </details>
                  @if (comparisonData.direct.warnings.length || comparisonData.limitations.length) {
                    <p class="muted">
                      Estimates have market freshness or data limitations:
                      {{
                        describeCodes(
                          comparisonData.direct.warnings.concat(comparisonData.limitations)
                        )
                      }}.
                    </p>
                  }
                } @else {
                  <p class="notice">
                    A comparison is unavailable because the recipe or its references are incomplete.
                  </p>
                }
              }
            </section>
            <section class="historical-details" aria-label="Historical profitability">
              <h3>Historical estimated profitability</h3>
              <p class="muted">
                Direct-material results use {{ scenarioLabel() }} prices and the auction-fee policy.
                These are estimates, not realized profits or current acquisition-path comparisons.
              </p>
              <div class="historical-cards">
                @for (entry of historicalPeriods(activity); track entry.label) {
                  <article class="historical-card">
                    <h4>{{ entry.label }}</h4>
                    <dl>
                      <div>
                        <dt>Typical profit / craft</dt>
                        <dd>{{ economicAmount(entry.period.medianProfitPerCraft) }}</dd>
                      </div>
                      <div>
                        <dt>Profitable observed periods</dt>
                        <dd>{{ percentage(entry.period.positiveProfitPeriodPercent) }}</dd>
                      </div>
                      <div>
                        <dt>Middle 50% profit range</dt>
                        <dd>
                          {{ economicAmount(entry.period.percentile25ProfitPerCraft) }} –
                          {{ economicAmount(entry.period.percentile75ProfitPerCraft) }}
                        </dd>
                      </div>
                      <div>
                        <dt>Output price: current / typical</dt>
                        <dd>
                          {{ economicAmount(entry.period.currentOutputPriceCopper) }} /
                          {{ economicAmount(entry.period.medianHistoricalOutputPriceCopper) }}
                          @if (entry.period.currentPriceVsHistoricalPercent != null) {
                            ({{ priceChange(entry.period.currentPriceVsHistoricalPercent) }})
                          }
                        </dd>
                      </div>
                      <div>
                        <dt>Coverage</dt>
                        <dd>
                          {{ count(entry.period.validObservationCount) }} /
                          {{ count(entry.period.expectedObservationCount) }}
                          ({{ percentage(entry.period.coveragePercent) }})
                          @if (!entry.period.sufficientCoverage) {
                            <small class="coverage-warning">Limited baseline</small>
                          }
                        </dd>
                      </div>
                      <div>
                        <dt>Observed span</dt>
                        <dd>{{ matchedHourSpan(entry.period) }}</dd>
                      </div>
                    </dl>
                  </article>
                }
              </div>
              <details class="methodology">
                <summary>How historical estimates are calculated</summary>
                <p class="muted">
                  Each sample uses the same UTC hour for every input and output. Missing prices are
                  excluded, never interpolated. Percentiles use nearest-rank; at least 50% hourly
                  coverage is required before showing a dependable-baseline indicator.
                </p>
              </details>
            </section>
          } @else if (view() === 'GATHERING' && selectedGathering(); as activity) {
            <h2>{{ missing(activity.name) }}</h2>
            <div class="context-links">
              <a
                routerLink="/professions"
                [queryParams]="{ profession: activity.profession, resourceId: activity.itemId }"
                >View resource in Professions</a
              >
              <a routerLink="/market" [queryParams]="{ itemId: itemId(activity.itemId) }"
                >View resource in Market</a
              >
            </div>
            <section class="related-processing" aria-label="Recipes using this resource">
              <h3>Processing options</h3>
              @for (recipe of processingRecipes(activity); track recipe.recipeId) {
                <button type="button" class="secondary" (click)="openProcessingRecipe(recipe)">
                  Compare {{ missing(recipe.name) }}
                </button>
              } @empty {
                <p class="muted">
                  No matching recipe appears in the current crafting results. Try a broader
                  eligibility filter to explore more recipes.
                </p>
              }
            </section>
            <p>
              Estimated market value per item:
              {{ currency(activity.marketPrice.unitCopper) }} ·
              {{ freshnessLabel(activity.marketPrice.freshness) }}
            </p>
            <p>
              Recorded inventory:
              {{ ownedQuantity(activity) == null ? 'Unknown' : count(ownedQuantity(activity)) }}
            </p>
            <section class="historical-details" aria-label="Historical resource prices">
              <h3>Observed resource prices</h3>
              <div class="historical-cards">
                @for (entry of historicalPricePeriods(activity); track entry.label) {
                  <article class="historical-card">
                    <h4>{{ entry.label }}</h4>
                    <dl>
                      <div>
                        <dt>Typical price</dt>
                        <dd>{{ economicAmount(entry.period.medianHistoricalPriceCopper) }}</dd>
                      </div>
                      <div>
                        <dt>Current vs typical</dt>
                        <dd>
                          {{ currency(activity.marketPrice.unitCopper) }} /
                          {{ economicAmount(entry.period.medianHistoricalPriceCopper) }}
                          ({{ priceChange(entry.period.currentPriceVsHistoricalPercent) }})
                        </dd>
                      </div>
                      <div>
                        <dt>Coverage</dt>
                        <dd>
                          {{ count(entry.period.validObservationCount) }} /
                          {{ count(entry.period.expectedObservationCount) }}
                          ({{ percentage(entry.period.coveragePercent) }})
                          @if (!entry.period.sufficientCoverage) {
                            <small class="coverage-warning">Limited baseline</small>
                          }
                        </dd>
                      </div>
                      <div>
                        <dt>Observed span</dt>
                        <dd>{{ priceHourSpan(entry.period) }}</dd>
                      </div>
                    </dl>
                  </article>
                }
              </div>
              <p class="muted">
                Historical prices use the selected scenario and do not estimate gathering speed,
                sale probability, or realized proceeds.
              </p>
            </section>
            <app-activity-details
              [reference]="activity.reference"
              [character]="character()"
              [opportunityEligibilityStatus]="activity.eligibility"
              [opportunityEligibilityReasons]="activity.eligibilityReasons"
            />
          } @else {
            <h2>Selected activity</h2>
            <p>Select a ranked activity to view its details.</p>
          }
        </section>
      </div>
    } @else if (!loading() && !error()) {
      <p>No opportunity data is available.</p>
    }
  `,
  styles: [
    `
      :host {
        display: block;
        min-width: 0;
      }
      .panel {
        min-width: 0;
        padding: 10px 12px;
        margin: 8px 0;
      }
      .controls,
      .panel-heading,
      .context-links {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: 8px 14px;
      }
      .controls label {
        display: grid;
        gap: 3px;
        font-size: 12px;
      }
      .controls .checkbox {
        display: flex;
        align-items: center;
        align-self: end;
        gap: 6px;
      }
      .panel-heading {
        justify-content: space-between;
      }
      .panel-heading h2 {
        margin: 0;
      }
      .coverage-warning {
        display: block;
        color: var(--color-warning, #9a5a00);
        font-size: 11px;
      }
      .historical-details {
        margin-top: 16px;
      }
      .sell-process-details,
      .related-processing {
        margin-top: 16px;
      }
      .sell-process-details > label {
        display: inline-grid;
        gap: 3px;
        margin: 4px 0 10px;
      }
      .comparison-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
        gap: 8px;
      }
      .comparison-grid article {
        min-width: 0;
        padding: 8px;
        border: 1px solid var(--border);
        border-radius: 6px;
      }
      .comparison-grid h4 {
        margin: 0 0 6px;
      }
      .comparison-grid dl,
      .processing-advantage {
        display: grid;
        gap: 7px;
        margin: 0;
      }
      .comparison-grid dl > div,
      .processing-advantage > div {
        display: grid;
        grid-template-columns: minmax(100px, 0.8fr) minmax(0, 1fr);
        gap: 8px;
      }
      .comparison-grid dt,
      .processing-advantage dt {
        color: var(--muted);
      }
      .comparison-grid dd,
      .processing-advantage dd {
        margin: 0;
        overflow-wrap: anywhere;
      }
      .processing-advantage {
        margin-top: 10px;
        padding: 8px;
        border: 1px solid var(--border);
        border-radius: 6px;
      }
      .related-processing button {
        margin: 0 6px 6px 0;
      }
      .historical-cards {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
        gap: 8px;
      }
      .historical-card {
        min-width: 0;
        padding: 8px;
        border: 1px solid var(--border);
        border-radius: 6px;
      }
      .historical-card h4 {
        margin: 0 0 6px;
      }
      .historical-card dl {
        display: grid;
        gap: 7px;
        margin: 0;
      }
      .historical-card dl > div {
        display: grid;
        grid-template-columns: minmax(100px, 0.8fr) minmax(0, 1fr);
        gap: 8px;
      }
      .historical-card dt {
        color: var(--muted);
      }
      .historical-card dd {
        margin: 0;
        overflow-wrap: anywhere;
      }
      .methodology {
        margin-top: 10px;
      }
      .workspace-grid {
        display: grid;
        grid-template-columns: minmax(0, 1fr) minmax(320px, 0.9fr);
        align-items: start;
        gap: 8px;
      }
      .ranking-panel[hidden] {
        display: none;
      }
      .table-scroll {
        max-height: min(58vh, 500px);
        overflow: auto;
        overscroll-behavior: contain;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        table-layout: fixed;
        font-size: 12px;
      }
      th,
      td {
        padding: 4px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
        overflow-wrap: anywhere;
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
      .row-select,
      .sort-button {
        padding: 2px 3px;
        border: 0;
        background: transparent;
        text-align: left;
        cursor: pointer;
      }
      .row-select {
        width: 100%;
      }
      .row-select:focus-visible,
      .sort-button:focus-visible {
        outline: 2px solid var(--accent);
        outline-offset: -2px;
      }
      small {
        display: block;
      }
      .secondary {
        color: var(--muted);
      }
      .warning,
      .notice,
      .incomplete {
        color: var(--negative, #e69a9a);
      }
      .notice,
      .warning {
        margin: 7px 0;
      }
      .status-confirmed,
      .freshness-fresh {
        color: var(--positive, #8fc9a2);
      }
      .status-conditional,
      .freshness-stale,
      .freshness-unknown {
        color: var(--accent);
      }
      .status-ineligible {
        color: var(--negative, #e69a9a);
      }
      .status-unknown,
      .freshness-unavailable {
        color: var(--muted);
      }
      .table-note,
      .limitations {
        font-size: 12px;
      }
      .detail-panel {
        max-height: calc(100dvh - 150px);
        overflow: auto;
        overscroll-behavior: contain;
      }
      .context-links {
        margin-bottom: 8px;
        font-size: 12px;
      }
      .error {
        color: var(--negative, #e69a9a);
      }
      .sr-only {
        position: absolute;
        width: 1px;
        height: 1px;
        padding: 0;
        margin: -1px;
        overflow: hidden;
        clip: rect(0, 0, 0, 0);
        white-space: nowrap;
        border: 0;
      }
      @media (max-width: 900px) {
        .workspace-grid {
          grid-template-columns: minmax(0, 1fr);
        }
        table[aria-label='Crafting opportunities'] {
          min-width: 600px;
        }
        table[aria-label='Gathering opportunities'] {
          min-width: 560px;
        }
        .detail-panel {
          max-height: none;
        }
      }
    `,
  ],
})
export class OpportunitiesPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'opportunities')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  private readonly drafts = inject(InventoryDrafts);
  private readonly synchronization = inject(SynchronizationCoordinator);

  readonly view = signal<OpportunityView>('CRAFTING');
  readonly scenario = signal<PricingScenario>('LOWEST_ASK');
  readonly professionFilter = signal('');
  readonly eligibilityFilter = signal<OpportunityEligibilityFilter>('AVAILABLE');
  readonly ownedMaterialsOnly = signal(false);
  readonly craftSort = signal<CraftSort>('RANK');
  readonly craftSortAscending = signal(false);
  readonly gatheringSort = signal<GatheringSort>('CURRENT');
  readonly gatheringSortAscending = signal(false);
  readonly comparisonBatches = signal(1);
  readonly retryVersion = signal(0);
  readonly characterRetryVersion = signal(0);
  readonly selectedRecipeId = signal<string | null>(null);
  readonly selectedGatheringKey = signal<string | null>(null);
  readonly response = signal<OpportunitiesResponse | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly character = signal<Character | null>(null);
  readonly characterLoading = signal(false);
  readonly characterError = signal<string | null>(null);
  readonly sellProcess = signal<SellVersusProcessResponse | null>(null);
  readonly sellProcessLoading = signal(false);
  readonly sellProcessError = signal<string | null>(null);
  readonly professions = computed(() => this.response()?.availableProfessions ?? []);
  private readonly marketPublication = computed(() => {
    const market = this.context.market();
    const datasetKey = `${market.region}|${market.ruleset}|${market.faction}`;
    return (
      this.synchronization
        .workflows()
        .find(
          (workflow) =>
            workflow.workflow === 'current-market' && workflow.datasetKey === datasetKey,
        )?.publishedAt ?? null
    );
  });
  readonly count = formatCount;
  readonly currency = formatCurrency;
  readonly missing = formatMissing;
  readonly economicAmount = formatEconomicAmount;

  private characterRequest = 0;
  private comparisonRequest = 0;

  constructor() {
    effect((onCleanup) => {
      const characterId = this.context.characterId();
      this.drafts.savedVersionFor(characterId);
      const scenario = this.scenario();
      const profession = this.professionFilter();
      const eligibilityFilter = this.eligibilityFilter();
      const ownedMaterialsOnly = this.ownedMaterialsOnly();
      const freshnessInterval = this.context.inventoryFreshnessInterval();
      this.retryVersion();
      this.marketPublication();

      this.response.set(null);
      this.error.set(null);
      this.loading.set(true);
      const subscription = this.api
        .opportunities(
          profession || null,
          characterId,
          scenario,
          freshnessInterval,
          ownedMaterialsOnly,
          eligibilityFilter,
        )
        .subscribe({
          next: (value) => {
            this.response.set(value);
            this.loading.set(false);
          },
          error: () => {
            this.loading.set(false);
            this.error.set('Opportunities could not be loaded. Try again.');
          },
        });
      onCleanup(() => subscription.unsubscribe());
    });

    effect((onCleanup) => {
      const characterId = this.context.characterId();
      this.characterRetryVersion();
      const request = ++this.characterRequest;
      this.character.set(null);
      this.characterError.set(null);
      this.characterLoading.set(!!characterId);
      if (!characterId) return;

      const subscription = this.api.character(characterId).subscribe({
        next: (value) => {
          if (request !== this.characterRequest || this.context.characterId() !== characterId)
            return;
          this.character.set(value);
          this.characterLoading.set(false);
        },
        error: () => {
          if (request !== this.characterRequest || this.context.characterId() !== characterId)
            return;
          this.characterLoading.set(false);
          this.characterError.set('Character inventory could not be loaded. Try again.');
        },
      });
      onCleanup(() => subscription.unsubscribe());
    });

    effect(() => {
      const data = this.response();
      if (!data) return;
      if (this.view() === 'CRAFTING') {
        const selected = this.selectedRecipeId();
        if (!data.crafting.some((item) => item.recipeId === selected)) {
          this.selectedRecipeId.set(data.crafting[0]?.recipeId ?? null);
        }
      } else {
        const selected = this.selectedGatheringKey();
        if (!data.gathering.some((item) => this.gatheringKey(item) === selected)) {
          this.selectedGatheringKey.set(
            data.gathering[0] ? this.gatheringKey(data.gathering[0]) : null,
          );
        }
      }
    });

    effect((onCleanup) => {
      const activity = this.selectedCrafting();
      const batches = this.comparisonBatches();
      const scenario = this.scenario();
      const characterId = this.context.characterId();
      const freshnessInterval = String(this.context.inventoryFreshnessInterval());
      const request = ++this.comparisonRequest;
      this.sellProcess.set(null);
      this.sellProcessError.set(null);
      if (!activity) {
        this.sellProcessLoading.set(false);
        return;
      }
      this.sellProcessLoading.set(true);
      const subscription = this.api
        .sellVersusProcess(activity.recipeId, batches, scenario, characterId, freshnessInterval)
        .subscribe({
          next: (value) => {
            if (request !== this.comparisonRequest) return;
            this.sellProcess.set(value);
            this.sellProcessLoading.set(false);
          },
          error: () => {
            if (request !== this.comparisonRequest) return;
            this.sellProcessLoading.set(false);
            this.sellProcessError.set('Sell-versus-process comparison could not be loaded.');
          },
        });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  retry(): void {
    this.retryVersion.update((value) => value + 1);
  }

  reloadCharacter(): void {
    this.characterRetryVersion.update((value) => value + 1);
  }

  setSort(sort: CraftSort): void {
    if (this.craftSort() === sort && sort !== 'RANK') {
      this.craftSortAscending.update((ascending) => !ascending);
      return;
    }
    this.craftSort.set(sort);
    this.craftSortAscending.set(sort === 'CASH');
  }

  setGatheringSort(sort: GatheringSort): void {
    if (this.gatheringSort() === sort) {
      this.gatheringSortAscending.update((ascending) => !ascending);
      return;
    }
    this.gatheringSort.set(sort);
    this.gatheringSortAscending.set(sort === 'PRICE_CHANGE');
  }

  sortAria(): 'ascending' | 'descending' {
    return this.craftSortAscending() ? 'ascending' : 'descending';
  }

  rankedGathering(): GatheringOpportunity[] {
    const rows = [...(this.response()?.gathering ?? [])];
    const sort = this.gatheringSort();
    const direction = this.gatheringSortAscending() ? 1 : -1;
    const value = (activity: GatheringOpportunity): number | bigint | null => {
      if (sort === 'CURRENT') return activity.marketPrice.unitCopper;
      if (sort === 'HISTORICAL') {
        return this.amountValue(
          activity.historicalMarketPrice.thirtyDay.medianHistoricalPriceCopper,
        );
      }
      return activity.historicalMarketPrice.thirtyDay.currentPriceVsHistoricalPercent;
    };
    return rows.sort((left, right) => {
      const leftPeriod = left.historicalMarketPrice.thirtyDay;
      const rightPeriod = right.historicalMarketPrice.thirtyDay;
      if (sort !== 'CURRENT' && leftPeriod.sufficientCoverage !== rightPeriod.sufficientCoverage) {
        return leftPeriod.sufficientCoverage ? -1 : 1;
      }
      const leftValue = value(left);
      const rightValue = value(right);
      if (leftValue == null && rightValue == null) return left.itemId.localeCompare(right.itemId);
      if (leftValue == null) return 1;
      if (rightValue == null) return -1;
      if (leftValue === rightValue) return left.itemId.localeCompare(right.itemId);
      return (leftValue < rightValue ? -1 : 1) * direction;
    });
  }

  rankedCrafting(): CraftingOpportunity[] {
    const rows = [...(this.response()?.crafting ?? [])];
    const sort = this.craftSort();
    if (sort === 'RANK') return rows;
    if (sort === 'HISTORICAL_CONSISTENCY') {
      const direction = this.craftSortAscending() ? 1 : -1;
      return rows.sort((left, right) => {
        const leftPeriod = left.historicalProfitability.thirtyDay;
        const rightPeriod = right.historicalProfitability.thirtyDay;
        if (leftPeriod.sufficientCoverage !== rightPeriod.sufficientCoverage) {
          return leftPeriod.sufficientCoverage ? -1 : 1;
        }
        const leftValue = leftPeriod.positiveProfitPeriodPercent;
        const rightValue = rightPeriod.positiveProfitPeriodPercent;
        if (leftValue == null && rightValue == null)
          return left.recipeId.localeCompare(right.recipeId);
        if (leftValue == null) return 1;
        if (rightValue == null) return -1;
        if (leftValue === rightValue) return left.recipeId.localeCompare(right.recipeId);
        return (leftValue < rightValue ? -1 : 1) * direction;
      });
    }
    const key =
      sort === 'PROFIT'
        ? (item: CraftingOpportunity) => item.economicProfitPerCraft
        : sort === 'HISTORICAL_PROFIT'
          ? (item: CraftingOpportunity) =>
              item.historicalProfitability.thirtyDay.medianProfitPerCraft
          : (item: CraftingOpportunity) => item.inventoryCashRequired;
    const direction = this.craftSortAscending() ? 1 : -1;
    return rows.sort((left, right) => {
      const leftValue = this.amountValue(key(left));
      const rightValue = this.amountValue(key(right));
      if (sort === 'HISTORICAL_PROFIT') {
        const leftPeriod = left.historicalProfitability.thirtyDay;
        const rightPeriod = right.historicalProfitability.thirtyDay;
        if (leftPeriod.sufficientCoverage !== rightPeriod.sufficientCoverage) {
          return leftPeriod.sufficientCoverage ? -1 : 1;
        }
      }
      if (leftValue == null && rightValue == null)
        return left.recipeId.localeCompare(right.recipeId);
      if (leftValue == null) return 1;
      if (rightValue == null) return -1;
      if (leftValue === rightValue) return left.recipeId.localeCompare(right.recipeId);
      return (leftValue < rightValue ? -1 : 1) * direction;
    });
  }

  selectedCrafting(): CraftingOpportunity | null {
    const id = this.selectedRecipeId();
    return this.response()?.crafting.find((item) => item.recipeId === id) ?? null;
  }

  historicalPeriods(activity: CraftingOpportunity): Array<{
    label: string;
    period: HistoricalProfitabilityPeriod;
  }> {
    return [
      { label: '7-day', period: activity.historicalProfitability.sevenDay },
      { label: '30-day', period: activity.historicalProfitability.thirtyDay },
    ];
  }

  historicalCoverageLabel(period: HistoricalProfitabilityPeriod): string {
    return period.sufficientCoverage
      ? `${this.count(period.validObservationCount)} of ${this.count(period.expectedObservationCount)} hourly observations`
      : `Limited coverage: ${this.count(period.validObservationCount)} of ${this.count(period.expectedObservationCount)} hourly observations; below 50% is not dependable`;
  }

  historicalPricePeriods(activity: GatheringOpportunity): Array<{
    label: string;
    period: HistoricalMarketPricePeriod;
  }> {
    return [
      { label: '7-day', period: activity.historicalMarketPrice.sevenDay },
      { label: '30-day', period: activity.historicalMarketPrice.thirtyDay },
    ];
  }

  priceCoverageLabel(period: HistoricalMarketPricePeriod): string {
    const confidence = period.sufficientCoverage
      ? 'coverage meets the provisional minimum'
      : 'below the 50% provisional minimum';
    return `${this.count(period.validObservationCount)} of ${this.count(period.expectedObservationCount)} hourly observations (${this.percentage(period.coveragePercent)}); ${confidence}`;
  }

  priceHourSpan(period: HistoricalMarketPricePeriod): string {
    if (period.firstObservedHour == null || period.lastObservedHour == null) {
      return 'No observations';
    }
    return `${formatDateTime(period.firstObservedHour)} – ${formatDateTime(period.lastObservedHour)}`;
  }

  matchedHourSpan(period: HistoricalProfitabilityPeriod): string {
    if (period.firstMatchedHour == null || period.lastMatchedHour == null) {
      return 'No aligned observations';
    }
    return `${formatDateTime(period.firstMatchedHour)} – ${formatDateTime(period.lastMatchedHour)}`;
  }

  percentage(value: number | null): string {
    return value == null || !Number.isFinite(value) ? '--' : `${value.toFixed(2)}%`;
  }

  priceChange(value: number | null): string {
    if (value == null || !Number.isFinite(value)) return '--';
    return `${value > 0 ? '+' : ''}${value.toFixed(2)}%`;
  }

  scenarioLabel(): string {
    return this.response()?.scenario === 'QUANTITY_WEIGHTED_MEDIAN'
      ? 'quantity-weighted median'
      : 'lowest ask';
  }

  selectedGathering(): GatheringOpportunity | null {
    const key = this.selectedGatheringKey();
    return this.response()?.gathering.find((item) => this.gatheringKey(item) === key) ?? null;
  }

  selectCrafting(activity: CraftingOpportunity): void {
    this.selectedRecipeId.set(activity.recipeId);
  }

  selectGathering(activity: GatheringOpportunity): void {
    this.selectedGatheringKey.set(this.gatheringKey(activity));
  }

  setComparisonBatches(value: number | null): void {
    if (value != null && Number.isSafeInteger(value) && value > 0) {
      this.comparisonBatches.set(value);
    }
  }

  processingRecipes(activity: GatheringOpportunity): CraftingOpportunity[] {
    const itemId = this.itemId(activity.itemId);
    if (itemId == null) return [];
    return (this.response()?.crafting ?? [])
      .filter((recipe) => recipe.direct.materials.some((material) => material.itemId === itemId))
      .slice(0, 5);
  }

  openProcessingRecipe(activity: CraftingOpportunity): void {
    this.view.set('CRAFTING');
    this.selectedRecipeId.set(activity.recipeId);
  }

  gatheringKey(activity: GatheringOpportunity): string {
    return `${activity.profession}:${activity.itemId}`;
  }

  selectedRecipe(): ProfessionRecipe | null {
    const activity = this.selectedCrafting();
    if (!activity) return null;
    const recipe = activity.direct.recipe;
    if (recipe) {
      return {
        ...recipe,
        id: activity.recipeId,
        profession: activity.profession,
        name: activity.name ?? recipe.name,
        outputItemId: activity.outputItemId ?? recipe.outputItemId,
      };
    }
    return {
      id: activity.recipeId,
      profession: activity.profession,
      name: activity.name,
      learnedSkill: null,
      outputQuantity: null,
      outputItemId: activity.outputItemId,
      outputItemName: null,
      outputItemSourceProvider: null,
      outputItemSourceObservedAt: null,
      outputItemRetrievedAt: null,
      verificationStatus: null,
      provenance: null,
      effectiveFields: {},
    };
  }

  selectedMaterials(): RecipeMaterial[] {
    const activity = this.selectedCrafting();
    if (!activity) return [];
    return activity.direct.materials.map((material) => ({
      recipeId: activity.recipeId,
      profession: activity.profession,
      itemId: material.itemId,
      name: material.name ?? '',
      itemSourceProvider: null,
      itemSourceObservedAt: null,
      itemRetrievedAt: null,
      quantity: null,
      verificationStatus: null,
      provenance: null,
      effectiveFields: material.effectiveFields ?? {},
    }));
  }

  selectedEconomics(): {
    direct: CraftingOpportunity['direct'];
    acquisition: AcquisitionResponse | null;
  } | null {
    const activity = this.selectedCrafting();
    if (!activity) return null;
    return {
      direct: activity.direct,
      acquisition: this.acquisitionResponse(activity.acquisition, activity),
    };
  }

  private acquisitionResponse(
    acquisition: OpportunityAcquisition | null,
    activity: CraftingOpportunity,
  ): AcquisitionResponse | null {
    if (!acquisition) return null;
    return { ...acquisition, direct: activity.direct };
  }

  ownedQuantity(activity: GatheringOpportunity): number | null {
    const itemId = this.itemId(activity.itemId);
    if (itemId == null) return null;
    return this.character()?.inventory?.find((item) => item.itemId === itemId)?.quantity ?? null;
  }

  itemId(value: string): number | null {
    if (!/^[1-9]\d*$/.test(value)) return null;
    const id = Number(value);
    return Number.isSafeInteger(id) ? id : null;
  }

  eligibilityLabel(status: string): string {
    const labels: Record<string, string> = {
      CONFIRMED: 'Confirmed',
      CONDITIONAL: 'Conditional',
      INELIGIBLE: 'Ineligible',
      UNKNOWN: 'Unknown',
    };
    return labels[status] ?? 'Unknown';
  }

  craftingEligibilityLabel(activity: CraftingOpportunity): string {
    if (activity.eligibilityReasons.includes('RECIPE_SKILL_REQUIREMENT_UNKNOWN')) {
      return 'Skill requirement unknown';
    }
    if (activity.eligibilityReasons.includes('RECIPE_SKILL_REQUIREMENT_UNVERIFIED')) {
      return 'Skill requirement unverified';
    }
    if (activity.eligibility === 'CONFIRMED') return 'Skill requirement met';
    if (activity.eligibility === 'INELIGIBLE') return 'Skill requirement unmet';
    if (activity.eligibilityReasons.includes('CHARACTER_NOT_SELECTED')) {
      return 'Character not selected';
    }
    if (activity.eligibilityReasons.includes('CHARACTER_SKILL_UNKNOWN')) {
      return 'Character skill unknown';
    }
    return this.eligibilityLabel(activity.eligibility);
  }

  gatheringEligibilityLabel(activity: GatheringOpportunity): string {
    if (activity.eligibilityReasons.includes('CHARACTER_NOT_SELECTED')) {
      return 'Character not selected';
    }
    if (activity.eligibilityReasons.includes('CHARACTER_SKILL_UNKNOWN')) {
      return 'Character skill unknown';
    }
    if (activity.eligibilityReasons.includes('GATHERING_SKILL_REQUIREMENT_UNKNOWN')) {
      return 'Skill requirement unknown';
    }
    if (activity.eligibilityReasons.includes('GATHERING_SKILL_REQUIREMENT_UNVERIFIED')) {
      return 'Skill requirement unverified';
    }
    if (activity.eligibilityReasons.includes('CHARACTER_SKILL_BELOW_GATHERING_REQUIREMENT')) {
      return 'Skill requirement unmet';
    }
    if (activity.eligibilityReasons.includes('REFERENCE_MARKS_INELIGIBLE')) {
      return 'Reference marked ineligible';
    }
    if (activity.eligibilityReasons.includes('GATHERING_ELIGIBILITY_UNCONFIRMED')) {
      return 'Skill met; reference unconfirmed';
    }
    return activity.eligibility === 'CONFIRMED'
      ? 'Skill and reference confirmed'
      : this.eligibilityLabel(activity.eligibility);
  }

  executionLabel(status: string): string {
    const labels: Record<string, string> = {
      CONFIRMED: 'Skill requirements met',
      CONDITIONAL: 'Execution unconfirmed',
      INELIGIBLE: 'Known skill gap',
      UNKNOWN: 'Requirements unknown',
    };
    return labels[status] ?? 'Execution unconfirmed';
  }

  acquisitionLabel(activity: CraftingOpportunity): string {
    if (activity.acquisitionEvaluationStatus !== 'EVALUATED') return 'Not evaluated';
    if (!activity.acquisition) return 'Evaluation data unavailable';
    if (activity.acquisition.verified && activity.acquisition.conditional)
      return 'Confirmed + conditional';
    if (activity.acquisition?.verified) return 'Confirmed alternative';
    if (activity.acquisition?.conditional) return 'Conditional alternative';
    return 'Evaluated; none returned';
  }

  acquisitionClass(activity: CraftingOpportunity): string {
    if (activity.acquisitionEvaluationStatus !== 'EVALUATED') return 'status-unknown';
    if (activity.acquisition?.conditional && !activity.acquisition.verified)
      return 'status-conditional';
    if (activity.acquisition?.verified) return 'status-confirmed';
    return 'status-unknown';
  }

  statusClass(status: string): string {
    return `status-${status.toLocaleLowerCase()}`;
  }

  craftingFreshness(activity: CraftingOpportunity): string {
    const markets = [...activity.direct.materials, ...activity.direct.outputs].map(
      (item) => item.market,
    );
    if (!markets.length) return 'Unknown';
    if (markets.some((item) => item.freshness === 'STALE')) return 'Stale';
    if (markets.some((item) => item.freshness === 'UNKNOWN' || !item.observedAt)) return 'Unknown';
    if (markets.every((item) => item.freshness === 'FRESH')) return 'Fresh';
    return 'Unavailable';
  }

  freshnessLabel(value: string): string {
    const labels: Record<string, string> = {
      FRESH: 'Fresh',
      STALE: 'Stale',
      UNKNOWN: 'Unknown',
      DISABLED: 'Freshness disabled',
    };
    return labels[value] ?? value;
  }

  freshnessClass(value: string): string {
    const status =
      value === 'STALE'
        ? 'stale'
        : value === 'UNKNOWN' || value === 'Unavailable'
          ? 'unknown'
          : value === 'FRESH' || value === 'Fresh'
            ? 'fresh'
            : 'unavailable';
    return `freshness-${status}`;
  }

  describeCodes(codes: string[]): string {
    return codes.map((code) => code.replaceAll('_', ' ').toLocaleLowerCase()).join(', ');
  }

  private amountValue(amount: { value: string | null } | null): bigint | null {
    if (!amount?.value || !/^-?\d+$/.test(amount.value)) return null;
    return BigInt(amount.value);
  }
}
