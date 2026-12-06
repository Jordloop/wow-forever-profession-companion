import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { map } from 'rxjs';
import { EXPECT_MARKET_UNAVAILABLE } from './error-handling';

export interface ProviderSource {
  key: string;
  licence: string;
  label: string;
  url: string;
}

export interface CatalogItem {
  id: number;
  name: string;
  vendorSellCopper: number | null;
  retrievedAt: string | null;
  sourceObservedAt?: string | null;
  verificationStatus: string;
  sourceProvider?: string | null;
  sources?: ProviderSource[];
  vendorSellSources?: ProviderSource[];
  vendorSellSourceProvider?: string | null;
  vendorSellSourceObservedAt?: string | null;
  vendorSellRetrievedAt?: string | null;
}

export interface InventoryTotal {
  itemId: number;
  name: string;
  itemSourceProvider?: string | null;
  characterCount: number;
  recordedTotal: number | null;
  hasUnknown: boolean;
  knownCharacterCount: number;
  totalCharacterCount: number;
  holdings: Array<{ characterId: string; quantity: number | null }>;
}

export interface InventoryTotalsPage {
  items: InventoryTotal[];
  totalCount: number;
}

export interface EffectiveReferenceField {
  sourceValue: unknown;
  sources: Array<{
    value: unknown;
    provider: string | null;
    provenance: string | null;
    sourceObservedAt: string | null;
    retrievedAt: string | null;
    verificationStatus: string | null;
    eligible: boolean;
    sources?: ProviderSource[];
  }>;
  assertions: Array<{
    value: unknown;
    verificationStatus: string;
    evidenceKind: string | null;
    evidenceUrl: string | null;
    evidenceNote: string | null;
    confirmedAt: string | null;
    provenance: string | null;
  }>;
  effectiveValue: unknown;
  precedence: string;
  verificationStatus: string;
  sourceProvider: string | null;
  provenance: string | null;
  sourceObservedAt: string | null;
  retrievedAt: string | null;
  correctionId: number | null;
  correctionEvidenceKind: string | null;
  correctionEvidenceUrl: string | null;
  correctionEvidenceNote: string | null;
  unresolved: boolean;
}

export interface ProfessionRecipe {
  id: string;
  profession: string;
  name: string | null;
  learnedSkill: number | null;
  outputQuantity: number | null;
  outputItemId: number | null;
  outputItemName: string | null;
  outputItemSourceProvider: string | null;
  outputItemSourceObservedAt: string | null;
  outputItemRetrievedAt: string | null;
  verificationStatus: string | null;
  provenance: string | null;
  sourceProvider?: string | null;
  sources?: ProviderSource[];
  trainingRequirements?: string[];
  sourceClassification?: string | null;
  skillOrange?: number | null;
  skillYellow?: number | null;
  skillGreen?: number | null;
  skillGrey?: number | null;
  category?: string | null;
  categoryParent?: string | null;
  outputQuantityMin?: number | null;
  outputQuantityMax?: number | null;
  effectiveFields: Record<string, EffectiveReferenceField>;
}

export interface ProfessionReference {
  profession: string;
  subjectType: string;
  contextKey: string;
  subjectKey: string;
  displayName: string | null;
  sourceDisplayName: string | null;
  itemSourceProvider?: string | null;
  sourceDisplayNameFromCatalog?: boolean;
  minimumSkill: number | null;
  rankCap: number | null;
  eligibilityStatus: string;
  verificationStatus: string | null;
  provenance: string | null;
  fields: Record<string, EffectiveReferenceField>;
}

export interface RecipeMaterial {
  recipeId: string;
  profession: string;
  itemId: number;
  name: string;
  itemSourceProvider: string | null;
  itemSourceObservedAt: string | null;
  itemRetrievedAt: string | null;
  quantity: number | null;
  verificationStatus: string | null;
  provenance: string | null;
  sources?: ProviderSource[];
  effectiveFields: Record<string, EffectiveReferenceField>;
}

export type PricingScenario = 'LOWEST_ASK' | 'QUANTITY_WEIGHTED_MEDIAN';
export interface ProfitabilityAmount {
  value: string | null;
  reasons: string[];
}
export interface ProfitabilityMarket {
  unitCopper: number | null;
  availability: string;
  provenance: string | null;
  observedAt: string | null;
  retrievedAt: string | null;
  publishedAt: string | null;
  freshness: 'FRESH' | 'STALE' | 'UNKNOWN' | 'DISABLED';
}
export interface ProfitabilityResponse {
  recipeId: string;
  characterId: string | null;
  batches: number;
  scenario: PricingScenario;
  calculatedAt?: string;
  marketScope: { region: string; ruleset: string; faction: string };
  mappingCoverage: MarketMappingCoverage | null;
  recipe?: ProfessionRecipe;
  policy: {
    saleCutPercent: number;
    feeRounding: string;
    feeAggregation: string;
    depositLossesIncluded: boolean;
    priceDisclaimer: string;
  };
  warnings: string[];
  reasons: string[];
  availability: string;
  materials: Array<{
    itemId: number;
    name?: string;
    effectiveFields?: Record<string, EffectiveReferenceField>;
    market: ProfitabilityMarket;
    inventory: { quantity: number | null; updatedAt: string | null; freshness: string };
  }>;
  outputs: Array<{ itemId: number; market: ProfitabilityMarket }>;
  calculation: {
    materials: Array<{
      itemId: number;
      required: ProfitabilityAmount;
      owned: ProfitabilityAmount;
      additionalNeeded: ProfitabilityAmount;
    }>;
    outputs: Array<{ itemId: number; quantity: ProfitabilityAmount }>;
    totalMaterialMarketValue: ProfitabilityAmount;
    buyAllAcquisitionCost: ProfitabilityAmount;
    inventoryCashRequired: ProfitabilityAmount;
    ownedOpportunityCost: ProfitabilityAmount;
    grossOutputValue: ProfitabilityAmount;
    auctionFee: ProfitabilityAmount;
    netSaleProceeds: ProfitabilityAmount;
    economicProfit: ProfitabilityAmount;
  } | null;
}

export interface SellVersusProcessProceeds {
  perCraft: ProfitabilityAmount;
  singleStackPerCraft: ProfitabilityAmount;
  requestedCrafts: ProfitabilityAmount;
  singleStackRequestedCrafts: ProfitabilityAmount;
  ownedStock: ProfitabilityAmount;
  singleStackOwnedStock: ProfitabilityAmount;
}

export interface SellVersusProcessComparison {
  ownedCraftsAvailable: ProfitabilityAmount;
  sellingInputs: SellVersusProcessProceeds;
  processingOutputs: SellVersusProcessProceeds;
  processingAdvantagePerCraft: ProfitabilityAmount;
  singleStackProcessingAdvantagePerCraft: ProfitabilityAmount;
  processingAdvantageRequested: ProfitabilityAmount;
  singleStackProcessingAdvantageRequested: ProfitabilityAmount;
  processingAdvantageOwnedStock: ProfitabilityAmount;
  singleStackProcessingAdvantageOwnedStock: ProfitabilityAmount;
}

export interface SellVersusProcessResponse {
  direct: ProfitabilityResponse;
  comparison: SellVersusProcessComparison | null;
  eligibility: string;
  eligibilityReasons: string[];
  skillRequirementsMet: boolean;
  limitations: string[];
}

export interface AcquisitionStep {
  action: 'USE_OWNED' | 'BUY' | 'CRAFT' | 'USE_SURPLUS';
  itemId: number;
  name: string | null;
  quantity: string;
  recipeId: string | null;
  recipeName: string | null;
  batches: string | null;
  produced: string | null;
  surplus: string | null;
  eligibility: 'VERIFIED' | 'CONDITIONAL' | 'INELIGIBLE' | null;
}

export interface AcquisitionPlanView {
  plan: {
    status: 'VERIFIED' | 'CONDITIONAL' | 'UNAVAILABLE';
    steps: AcquisitionStep[];
    surplus: Array<{ itemId: number; name: string | null; quantity: string }>;
    cashRequired: ProfitabilityAmount;
    ownedOpportunityCost: ProfitabilityAmount;
    economicMaterialCost: ProfitabilityAmount;
    limitations: string[];
  };
  economicProfit: ProfitabilityAmount;
  cashSavings: ProfitabilityAmount;
}

export interface AcquisitionResponse {
  direct: ProfitabilityResponse;
  verified: AcquisitionPlanView | null;
  conditional: AcquisitionPlanView | null;
  items: Array<{
    itemId: number;
    name: string | null;
    market: ProfitabilityMarket;
    inventory: { quantity: number | null; updatedAt: string | null; freshness: string };
  }>;
  references: Array<{
    recipeId: string;
    recipe: ProfessionRecipe;
    materials: RecipeMaterial[];
  }>;
  limitations: string[];
  warnings: string[];
  selectionPolicy: string;
}

export interface OpportunityAcquisition {
  verified: AcquisitionPlanView | null;
  conditional: AcquisitionPlanView | null;
  items: AcquisitionResponse['items'];
  references: AcquisitionResponse['references'];
  limitations: string[];
  warnings: string[];
  selectionPolicy: string;
}

export interface HistoricalProfitabilityPeriod {
  medianProfitPerCraft: ProfitabilityAmount;
  percentile25ProfitPerCraft: ProfitabilityAmount;
  percentile75ProfitPerCraft: ProfitabilityAmount;
  currentOutputPriceCopper: ProfitabilityAmount;
  medianHistoricalOutputPriceCopper: ProfitabilityAmount;
  currentPriceVsHistoricalPercent: number | null;
  positiveProfitPeriodPercent: number | null;
  validObservationCount: number;
  expectedObservationCount: number;
  coveragePercent: number;
  firstMatchedHour: string | null;
  lastMatchedHour: string | null;
  sufficientCoverage: boolean;
  limitations: string[];
}

export interface HistoricalProfitabilityEstimate {
  quantileMethod: string;
  sevenDay: HistoricalProfitabilityPeriod;
  thirtyDay: HistoricalProfitabilityPeriod;
}

export interface HistoricalMarketPricePeriod {
  medianHistoricalPriceCopper: ProfitabilityAmount;
  currentPriceCopper: ProfitabilityAmount;
  currentPriceVsHistoricalPercent: number | null;
  validObservationCount: number;
  expectedObservationCount: number;
  coveragePercent: number;
  firstObservedHour: string | null;
  lastObservedHour: string | null;
  sufficientCoverage: boolean;
  limitations: string[];
}

export interface HistoricalMarketPriceEstimate {
  sevenDay: HistoricalMarketPricePeriod;
  thirtyDay: HistoricalMarketPricePeriod;
}

export type OpportunityEligibilityFilter = 'AVAILABLE' | 'POTENTIAL' | 'ALL';

export interface CraftingOpportunity {
  rank: number;
  recipeId: string;
  profession: string;
  name: string | null;
  outputItemId: number | null;
  eligibility: string;
  eligibilityReasons: string[];
  recipeKnowledge: string;
  executionStatus: string;
  profitabilityStatus: string;
  economicProfitPerCraft: ProfitabilityAmount | null;
  inventoryCashRequired: ProfitabilityAmount | null;
  canUseOwnedMaterials: boolean;
  ownedMaterialStatus: string;
  acquisitionEvaluationStatus: string;
  direct: ProfitabilityResponse;
  acquisition: OpportunityAcquisition | null;
  historicalProfitability: HistoricalProfitabilityEstimate;
}

export interface GatheringOpportunity {
  rank: number;
  profession: string;
  itemId: string;
  name: string | null;
  eligibility: string;
  eligibilityReasons: string[];
  minimumSkill: number | null;
  characterSkill: number | null;
  referenceEligibility: string | null;
  marketPrice: ProfitabilityMarket;
  marketValueStatus: string;
  historicalMarketPrice: HistoricalMarketPriceEstimate;
  reference: ProfessionReference;
}

export interface OpportunitiesResponse {
  calculatedAt: string;
  characterId: string | null;
  scenario: PricingScenario;
  eligibilityFilter: OpportunityEligibilityFilter;
  marketScope: { region: string; ruleset: string; faction: string };
  mappingCoverage: MarketMappingCoverage | null;
  availableProfessions: string[];
  candidateLimitReached: boolean;
  acquisitionEvaluationComplete: boolean;
  ownedMaterialSearchComplete: boolean;
  resultsTruncated: boolean;
  ownedMaterialsOnly: boolean;
  crafting: CraftingOpportunity[];
  gathering: GatheringOpportunity[];
  limitations: string[];
  warnings: string[];
}

export interface ReferenceCorrection {
  id: number;
  profession: string | null;
  subjectType: string;
  contextKey: string;
  subjectKey: string;
  fieldName: string;
  correctedValue: string | null;
  evidenceKind: string | null;
  evidenceUrl: string | null;
  evidenceNote: string | null;
  precedence: string;
  state: string;
  resolutionIssue: string | null;
  verificationStatus: string;
  confirmedAt: string | null;
}

export interface MarketItem extends CatalogItem {
  minimumCopper: number | null;
  medianCopper: number | null;
  quantityWeightedMedianCopper?: number | null;
  supply: number | null;
  supplyComplete?: boolean;
  listingCount?: number | null;
  maximumCopper?: number | null;
  maximumVerified?: boolean;
  medianMethod?: string;
  listingRecordsSupported?: boolean;
  observedAt: string;
  retrievedAt: string;
  publishedAt?: string | null;
  provenance: string;
  region: string;
  ruleset: string;
  faction: string;
}

export interface MarketListing {
  providerListingId: string | null;
  unitPriceCopper: number;
  availableQuantity: number | null;
  timeLeft: string | null;
  provider: string;
  provenance: string;
  observedAt: string;
  retrievedAt: string;
  publishedAt: string;
}

export interface MarketHistoryObservation {
  observedAt: string;
  minimumCopper: number | null;
  medianCopper: number | null;
  quantityWeightedMedianCopper: number | null;
  listingCount: number | null;
  maximumCopper: number | null;
  maximumVerified: boolean;
  supply: number | null;
  supplyComplete: boolean;
  medianMethod: string | null;
  provenance: string | null;
  retrievedAt: string | null;
}

export interface Character {
  id: string;
  name: string;
  professions?: Array<{ profession: string; skillLevel: number; rankCap: number | null }>;
  inventory?: Array<{
    itemId: number;
    name: string;
    quantity: number | null;
    updatedAt?: string | null;
  }>;
  goals?: Array<{ profession: string; targetSkill: number; strategy: string }>;
}

export interface SyncWorkflowStatus {
  workflow: string;
  datasetKey: string;
  provider: string | null;
  availability: string;
  status: string;
  phase: string | null;
  progressCurrent: number | null;
  progressTotal: number | null;
  activeExecutionId: string | null;
  lastAttemptAt: string | null;
  lastSuccessAt: string | null;
  observedAt: string | null;
  retrievedAt: string | null;
  publishedAt: string | null;
  nextEligibleAt: string | null;
  contentFingerprint: string | null;
  cached: boolean;
  failureReason: string | null;
  coverage: SyncCoverage | null;
}

export interface SyncCoverage {
  transportRecords: number;
  rightsClearedRecords: number;
  usableRecords: number;
  excludedRightsRecords: number;
  excludedContractRecords: number;
}

export interface MarketMappingCoverage {
  marketKey: string;
  sourceComplete: boolean;
  mappingComplete: boolean;
  totalItems: number;
  mappedItems: number;
  unresolvedItems: number;
  executionId: string;
  observedAt: string;
}

export interface SyncExecution {
  id: string;
  workflow: string;
  datasetKey: string;
  triggerType: string;
  provider: string | null;
  correlationId: string;
  status: string;
  phase: string | null;
  progressCurrent: number | null;
  progressTotal: number | null;
  queuedAt: string;
  startedAt: string | null;
  completedAt: string | null;
  nextAttemptAt: string | null;
  sourceObservedAt: string | null;
  retrievedAt: string | null;
  publishedAt: string | null;
  cached: boolean;
  failureCode: string | null;
  failureReason: string | null;
  coverage: SyncCoverage | null;
}

export interface SyncProviderAttempt {
  id: number;
  executionId: string | null;
  attemptNumber: number | null;
  workflow: string;
  provider: string | null;
  startedAt: string;
  completedAt: string | null;
  status: string;
  retryAfterAt: string | null;
  sourceObservedAt: string | null;
  retrievedAt: string | null;
  failureCode: string | null;
  failureReason: string | null;
}

export interface MarketScopeRequest {
  region: string;
  ruleset: string;
  faction: string;
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  items(query = '', limit?: number, offset = 0) {
    const url = `/api/v1/catalog/items?q=${encodeURIComponent(query)}`;
    if (limit == null) return this.http.get<CatalogItem[]>(url);
    return this.http
      .get<CatalogItem[]>(`${url}&limit=${limit}&offset=${offset}`, { observe: 'response' })
      .pipe(
        map((response) => {
          if (response.body == null) throw new Error('The catalog response is empty.');
          return response.headers.get('X-Catalog-Paginated') === 'true'
            ? response.body
            : response.body.slice(offset, offset + limit);
        }),
      );
  }

  item(itemId: number) {
    return this.http.get<CatalogItem>(`/api/v1/catalog/items/${itemId}`);
  }

  market(itemId: number) {
    return this.http.get<MarketItem>(`/api/v1/markets/${itemId}`, {
      context: new HttpContext().set(EXPECT_MARKET_UNAVAILABLE, true),
    });
  }

  marketCoverage() {
    return this.http.get<MarketMappingCoverage | null>('/api/v1/markets/coverage');
  }

  history(itemId: number) {
    return this.http.get<MarketHistoryObservation[]>(`/api/v1/markets/${itemId}/history`);
  }

  marketListings(itemId: number, limit = 100, offset = 0) {
    return this.http.get<MarketListing[]>(
      `/api/v1/markets/${itemId}/listings?limit=${limit}&offset=${offset}`,
    );
  }

  syncStatus() {
    return this.http.get<SyncWorkflowStatus[]>('/api/v1/sync/status');
  }

  triggerSync(workflow: string, market?: MarketScopeRequest) {
    return this.http.post<SyncExecution>(
      `/api/v1/sync/${encodeURIComponent(workflow)}/run`,
      market ?? null,
    );
  }

  syncExecution(id: string) {
    return this.http.get<SyncExecution>(`/api/v1/sync/runs/${encodeURIComponent(id)}`);
  }

  syncExecutions(limit = 50) {
    return this.http.get<SyncExecution[]>(`/api/v1/sync/executions?limit=${limit}`);
  }

  syncAttempts(limit = 50) {
    return this.http.get<SyncProviderAttempt[]>(`/api/v1/sync/attempts?limit=${limit}`);
  }

  watchlist() {
    return this.http.get<
      Array<{
        itemId: number;
        name: string;
        itemSourceProvider?: string | null;
        minimumCopper: number | null;
        medianCopper: number | null;
        quantityWeightedMedianCopper: number | null;
        supply: number | null;
        supplyComplete: boolean | null;
        listingCount: number | null;
        maximumCopper: number | null;
        maximumVerified: boolean | null;
        listingRecordsSupported: boolean | null;
        observedAt: string | null;
        retrievedAt: string | null;
        publishedAt: string | null;
        provenance: string | null;
      }>
    >('/api/v1/markets/watchlist');
  }

  addWatchlist(itemId: number) {
    return this.http.put<{ itemId: number; watched: boolean }>(
      `/api/v1/markets/watchlist/${itemId}`,
      {},
    );
  }

  removeWatchlist(itemId: number) {
    return this.http.delete(`/api/v1/markets/watchlist/${itemId}`);
  }

  characters() {
    return this.http.get<Character[]>('/api/v1/characters');
  }

  character(id: string) {
    return this.http.get<Character>(`/api/v1/characters/${id}`);
  }

  createCharacter(
    name: string,
    professions: Array<{ profession: string; skillLevel: number; rankCap: number | null }>,
  ) {
    return this.http.post<{ id: string; name: string }>('/api/v1/characters', {
      name,
      professions,
    });
  }

  deleteCharacter(id: string) {
    return this.http.delete(`/api/v1/characters/${id}`);
  }

  updateCharacter(id: string, name: string) {
    return this.http.put<{ id: string; name: string }>(`/api/v1/characters/${id}`, { name });
  }

  updateCharacterProfile(
    id: string,
    name: string,
    professions: Array<{
      profession: string;
      skillLevel: number | null;
      rankCap: number | null;
      targetSkill: number | null;
      strategy: string | null;
      remove: boolean;
      clearGoal: boolean;
    }>,
  ) {
    return this.http.put<{ id: string; name: string }>(`/api/v1/characters/${id}/profile`, {
      name,
      professions,
    });
  }

  setProfession(
    characterId: string,
    profession: string,
    skillLevel: number,
    rankCap: number | null,
  ) {
    return this.http.put(`/api/v1/characters/${characterId}/professions/${profession}`, {
      skillLevel,
      rankCap,
    });
  }

  removeProfession(characterId: string, profession: string) {
    return this.http.delete(`/api/v1/characters/${characterId}/professions/${profession}`);
  }

  setInventory(characterId: string, itemId: number, quantity: number | null) {
    return this.http.put(`/api/v1/characters/${characterId}/inventory/${itemId}`, { quantity });
  }

  setInventoryBulk(
    characterId: string,
    updates: Array<{ itemId: number; quantity: number | null } | { itemId: number; remove: true }>,
  ) {
    const endpoint = updates.some((update) => 'remove' in update) ? '/changes' : '';
    return this.http.put<{ updated: number }>(
      `/api/v1/characters/${characterId}/inventory${endpoint}`,
      updates,
    );
  }

  inventoryTotals(limit: number, offset = 0, search = '') {
    const filter = search.trim();
    const query = filter ? `&search=${encodeURIComponent(filter)}` : '';
    return this.http
      .get<InventoryTotal[]>(`/api/v1/inventory/totals?limit=${limit}&offset=${offset}${query}`, {
        observe: 'response',
      })
      .pipe(
        map((response) => {
          if (response.body == null) throw new Error('The inventory totals response is empty.');
          if (filter && response.headers.get('X-Inventory-Totals-Filtered') !== 'true') {
            throw new Error('The inventory totals server does not support filtering.');
          }
          if (response.headers.get('X-Inventory-Totals-Paginated') !== 'true') {
            return {
              items: response.body.slice(offset, offset + limit),
              totalCount: response.body.length,
            };
          }
          const countHeader = response.headers.get('X-Inventory-Totals-Count');
          if (countHeader == null) throw new Error('The inventory totals count is missing.');
          const totalCount = Number(countHeader);
          if (!Number.isSafeInteger(totalCount) || totalCount < 0) {
            throw new Error('The inventory totals count is invalid.');
          }
          return { items: response.body, totalCount };
        }),
      );
  }

  setGoal(characterId: string, profession: string, targetSkill: number, strategy: string) {
    return this.http.put(`/api/v1/characters/${characterId}/goals/${profession}`, {
      targetSkill,
      strategy,
    });
  }

  recipes(profession = '') {
    return this.http.get<ProfessionRecipe[]>(
      `/api/v1/catalog/recipes?profession=${encodeURIComponent(profession)}`,
    );
  }

  recipeMaterials(recipeId: string) {
    return this.http.get<RecipeMaterial[]>(
      `/api/v1/catalog/recipes/${encodeURIComponent(recipeId)}/materials`,
    );
  }

  profitability(
    recipeId: string,
    batches: number,
    scenario: PricingScenario,
    characterId: string | null,
    inventoryFreshnessInterval: string,
  ) {
    const params: Record<string, string> = {
      batches: String(batches),
      scenario,
      inventoryFreshnessInterval,
    };
    if (characterId) params['characterId'] = characterId;
    return this.http.get<ProfitabilityResponse>(
      `/api/v1/profitability/recipes/${encodeURIComponent(recipeId)}`,
      { params },
    );
  }

  acquisition(
    recipeId: string,
    batches: number,
    scenario: PricingScenario,
    characterId: string | null,
    inventoryFreshnessInterval: string,
  ) {
    const params: Record<string, string> = {
      batches: String(batches),
      scenario,
      inventoryFreshnessInterval,
    };
    if (characterId) params['characterId'] = characterId;
    return this.http.get<AcquisitionResponse>(
      `/api/v1/profitability/recipes/${encodeURIComponent(recipeId)}/acquisition`,
      { params },
    );
  }

  sellVersusProcess(
    recipeId: string,
    batches: number,
    scenario: PricingScenario,
    characterId: string | null,
    inventoryFreshnessInterval: string,
  ) {
    const params: Record<string, string> = {
      batches: String(batches),
      scenario,
      inventoryFreshnessInterval,
    };
    if (characterId) params['characterId'] = characterId;
    return this.http.get<SellVersusProcessResponse>(
      `/api/v1/opportunities/recipes/${encodeURIComponent(recipeId)}/sell-versus-process`,
      { params },
    );
  }

  opportunities(
    profession: string | null,
    characterId: string | null,
    scenario: PricingScenario,
    inventoryFreshnessInterval: number | string,
    ownedMaterialsOnly: boolean,
    eligibilityFilter: OpportunityEligibilityFilter = 'AVAILABLE',
  ) {
    const params: Record<string, string> = {
      scenario,
      inventoryFreshnessInterval: String(inventoryFreshnessInterval),
      ownedMaterialsOnly: String(ownedMaterialsOnly),
      eligibility: eligibilityFilter,
      limit: '100',
    };
    if (profession) params['profession'] = profession;
    if (characterId) params['characterId'] = characterId;
    return this.http.get<OpportunitiesResponse>('/api/v1/opportunities', { params });
  }

  professionReference(profession = '') {
    return this.http.get<ProfessionReference[]>(
      `/api/v1/reference/professions?profession=${encodeURIComponent(profession)}`,
    );
  }

  corrections() {
    return this.http.get<ReferenceCorrection[]>('/api/v1/reference/corrections');
  }

  saveCorrection(value: {
    profession: string;
    subjectType: string;
    contextKey: string;
    subjectKey: string;
    fieldName: string;
    correctedValue: string;
    evidenceKind: string | null;
    evidenceUrl: string;
    evidenceNote: string;
  }) {
    return this.http.put<ReferenceCorrection>('/api/v1/reference/corrections', value);
  }

  updateCorrection(
    id: number,
    value: {
      profession: string;
      subjectType: string;
      contextKey: string;
      subjectKey: string;
      fieldName: string;
      correctedValue: string;
      evidenceKind: string | null;
      evidenceUrl: string;
      evidenceNote: string;
    },
  ) {
    return this.http.put<ReferenceCorrection>(`/api/v1/reference/corrections/${id}`, value);
  }

  resolveCorrection(
    id: number,
    value: {
      profession: string;
      subjectType: string;
      contextKey: string;
      subjectKey: string;
      fieldName: string;
      correctedValue: string;
      evidenceKind: string | null;
      evidenceUrl: string;
      evidenceNote: string;
    },
  ) {
    return this.http.put<ReferenceCorrection>(`/api/v1/reference/corrections/${id}/resolve`, value);
  }

  confirmCorrection(id: number) {
    return this.http.put(`/api/v1/reference/corrections/${id}/confirm`, {});
  }

  removeCorrection(id: number) {
    return this.http.delete<void>(`/api/v1/reference/corrections/${id}`);
  }

  gatheringAssertions(profession = '') {
    return this.http.get<
      Array<{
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
      }>
    >(`/api/v1/reference/gathering-assertions?profession=${encodeURIComponent(profession)}`);
  }

  saveGatheringAssertion(value: {
    profession: string;
    canonicalItemId: number;
    minimumSkill: number | null;
    eligibilityStatus: string;
    evidenceKind: string | null;
    evidenceUrl: string;
    evidenceNote: string;
  }) {
    return this.http.put('/api/v1/reference/gathering-assertions', value);
  }

  confirmGatheringAssertion(id: number) {
    return this.http.put(`/api/v1/reference/gathering-assertions/${id}/confirm`, {});
  }

  removeGatheringAssertion(id: number) {
    return this.http.delete<void>(`/api/v1/reference/gathering-assertions/${id}`);
  }
}
