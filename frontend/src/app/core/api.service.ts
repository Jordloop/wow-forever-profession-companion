import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

export interface CatalogItem {
  id: number;
  name: string;
  vendorSellCopper: number | null;
  retrievedAt: string | null;
  verificationStatus: string;
}

export interface MarketItem extends CatalogItem {
  minimumCopper: number | null;
  medianCopper: number | null;
  supply: number | null;
  observedAt: string;
  retrievedAt: string;
  provenance: string;
  region: string;
  ruleset: string;
  faction: string;
}

export interface Character {
  id: string;
  name: string;
  professions?: Array<{ profession: string; skillLevel: number; rankCap: number | null }>;
  inventory?: Array<{ itemId: number; name: string; quantity: number | null; updatedAt: string }>;
  goals?: Array<{ profession: string; targetSkill: number; strategy: string }>;
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  items(query = '') {
    return this.http.get<CatalogItem[]>(`/api/v1/catalog/items?q=${encodeURIComponent(query)}`);
  }

  market(itemId: number) {
    return this.http.get<MarketItem>(`/api/v1/markets/${itemId}`);
  }

  history(itemId: number) {
    return this.http.get<
      Array<{
        observedAt: string;
        minimumCopper: number | null;
        medianCopper: number | null;
        maximumCopper: number | null;
      }>
    >(`/api/v1/markets/${itemId}/history`);
  }

  syncStatus() {
    return this.http.get<
      Array<{
        workflow: string;
        status: string;
        lastSuccessAt: string | null;
        observedAt: string | null;
        fixtureBacked: boolean;
        failureReason: string | null;
      }>
    >('/api/v1/sync/status');
  }

  runSync(workflow: string, failure = false) {
    return this.http.post<{ status: string; message: string }>(
      `/api/v1/sync/${workflow}/run?failure=${failure}`,
      {},
    );
  }

  syncAttempts() {
    return this.http.get<
      Array<{
        workflow: string;
        startedAt: string;
        completedAt: string | null;
        status: string;
        failureReason: string | null;
        fixtureBacked: boolean;
      }>
    >('/api/v1/sync/attempts');
  }

  watchlist() {
    return this.http.get<
      Array<{
        itemId: number;
        name: string;
        minimumCopper: number | null;
        medianCopper: number | null;
        observedAt: string | null;
        retrievedAt: string | null;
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
    professions: Array<{ profession: string; skillLevel: number; rankCap: number }>,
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
    updates: Array<{ itemId: number; quantity: number | null }>,
  ) {
    return this.http.put<{ updated: number }>(
      `/api/v1/characters/${characterId}/inventory`,
      updates,
    );
  }

  inventoryTotals() {
    return this.http.get<
      Array<{
        itemId: number;
        name: string;
        characterCount: number;
        recordedTotal: number | null;
        hasUnknown: boolean;
      }>
    >('/api/v1/inventory/totals');
  }

  setGoal(characterId: string, profession: string, targetSkill: number, strategy: string) {
    return this.http.put(`/api/v1/characters/${characterId}/goals/${profession}`, {
      targetSkill,
      strategy,
    });
  }

  recipes(profession = '') {
    return this.http.get<
      Array<{
        id: string;
        profession: string;
        name: string;
        learnedSkill: number | null;
        outputQuantity: number | null;
        outputItemId: number | null;
        outputItemName: string | null;
        verificationStatus: string;
        provenance: string;
      }>
    >(`/api/v1/catalog/recipes?profession=${encodeURIComponent(profession)}`);
  }

  recipeMaterials(recipeId: string) {
    return this.http.get<Array<{ itemId: number; name: string; quantity: number }>>(
      `/api/v1/catalog/recipes/${recipeId}/materials`,
    );
  }

  professionReference(profession = '') {
    return this.http.get<
      Array<{
        profession: string;
        subjectType: string;
        subjectKey: string;
        displayName: string;
        minimumSkill: number | null;
        rankCap: number | null;
        verificationStatus: string;
        provenance: string;
      }>
    >(`/api/v1/reference/professions?profession=${encodeURIComponent(profession)}`);
  }

  corrections() {
    return this.http.get<
      Array<{
        subjectType: string;
        subjectKey: string;
        fieldName: string;
        correctedValue: string | null;
        evidenceNote: string | null;
        precedence: string;
        verificationStatus: string;
      }>
    >('/api/v1/reference/corrections');
  }

  saveCorrection(value: {
    subjectType: string;
    subjectKey: string;
    fieldName: string;
    correctedValue: string;
    evidenceNote: string;
    verificationStatus: string;
  }) {
    return this.http.put('/api/v1/reference/corrections', value);
  }
}
