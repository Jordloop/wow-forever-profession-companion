import { Injectable, signal } from '@angular/core';
import {
  InventoryFreshnessInterval,
  isInventoryFreshnessInterval,
  parseInventoryFreshnessInterval,
} from '../shared/freshness';

const DEFAULT_CHARACTER_STORAGE_KEY = 'profession-companion.default-character-id';
const INVENTORY_FRESHNESS_STORAGE_KEY = 'profession-companion.inventory-freshness-interval-days';

@Injectable({ providedIn: 'root' })
export class ApplicationContext {
  private readonly selectedMarket = signal({
    region: 'US',
    ruleset: 'Normal',
    faction: 'Alliance',
  });
  readonly market = this.selectedMarket.asReadonly();
  private readonly selectedCharacter = signal<string | null>(null);
  readonly characterId = this.selectedCharacter.asReadonly();
  private readonly preferredCharacter = signal<string | null>(null);
  readonly defaultCharacterId = this.preferredCharacter.asReadonly();
  readonly defaultCharacterError = signal<string | null>(null);
  private readonly preferredInventoryFreshnessInterval = signal<InventoryFreshnessInterval>(7);
  readonly inventoryFreshnessInterval = this.preferredInventoryFreshnessInterval.asReadonly();
  readonly inventoryFreshnessError = signal<string | null>(null);
  readonly characters = signal<Array<{ id: string; name: string }>>([]);
  readonly characterListError = signal<string | null>(null);
  private readonly unsavedEdits = signal(false);
  readonly hasUnsavedEdits = this.unsavedEdits.asReadonly();
  private characterListRequest = 0;
  private startupCharacterSelectionPending = true;

  constructor() {
    try {
      if (typeof localStorage !== 'undefined') {
        this.preferredCharacter.set(localStorage.getItem(DEFAULT_CHARACTER_STORAGE_KEY) || null);
      }
    } catch {
      this.defaultCharacterError.set('The default character preference could not be loaded.');
    }
    try {
      if (typeof localStorage !== 'undefined') {
        const storedInterval = localStorage.getItem(INVENTORY_FRESHNESS_STORAGE_KEY);
        if (storedInterval !== null) {
          const interval = parseInventoryFreshnessInterval(storedInterval);
          if (interval === null) {
            this.inventoryFreshnessError.set(
              'The saved inventory freshness preference is invalid; using 7 days.',
            );
          } else {
            this.preferredInventoryFreshnessInterval.set(interval);
          }
        }
      }
    } catch {
      this.inventoryFreshnessError.set('The inventory freshness preference could not be loaded.');
    }
  }

  selectCharacter(id: string | null): void {
    this.selectedCharacter.set(id);
  }

  setDefaultCharacter(id: string | null): boolean {
    if (id !== null && !this.characters().some((character) => character.id === id)) {
      this.defaultCharacterError.set('Choose an available character as the default.');
      return false;
    }
    try {
      if (id === null) localStorage.removeItem(DEFAULT_CHARACTER_STORAGE_KEY);
      else localStorage.setItem(DEFAULT_CHARACTER_STORAGE_KEY, id);
    } catch {
      this.defaultCharacterError.set('The default character preference could not be saved.');
      return false;
    }
    this.preferredCharacter.set(id);
    this.defaultCharacterError.set(null);
    return true;
  }

  setInventoryFreshnessInterval(value: unknown): boolean {
    const interval =
      typeof value === 'string'
        ? parseInventoryFreshnessInterval(value)
        : isInventoryFreshnessInterval(value)
          ? value
          : null;
    if (interval === null) {
      this.inventoryFreshnessError.set('Choose a supported inventory freshness interval.');
      return false;
    }
    try {
      if (typeof localStorage === 'undefined') throw new Error('Local storage is unavailable.');
      localStorage.setItem(INVENTORY_FRESHNESS_STORAGE_KEY, String(interval));
    } catch {
      this.inventoryFreshnessError.set('The inventory freshness preference could not be saved.');
      return false;
    }
    this.preferredInventoryFreshnessInterval.set(interval);
    this.inventoryFreshnessError.set(null);
    return true;
  }

  setMarket(market: { region: string; ruleset: string; faction: string }): void {
    this.selectedMarket.set(market);
  }

  beginCharacterListRequest(): number {
    this.characterListRequest += 1;
    this.characterListError.set(null);
    return this.characterListRequest;
  }

  setCharacters(
    characters: Array<{ id: string; name: string }>,
    request = this.characterListRequest,
  ): boolean {
    if (request !== this.characterListRequest) return false;
    this.characters.set(characters);
    this.characterListError.set(null);
    if (this.startupCharacterSelectionPending) {
      this.startupCharacterSelectionPending = false;
      if (
        this.preferredCharacter() &&
        !characters.some((character) => character.id === this.preferredCharacter())
      ) {
        this.clearUnavailableDefault();
      }
      if (!this.selectedCharacter() && this.preferredCharacter()) {
        this.selectedCharacter.set(this.preferredCharacter());
      }
    } else if (
      this.preferredCharacter() &&
      !characters.some((character) => character.id === this.preferredCharacter())
    ) {
      this.clearUnavailableDefault();
    }
    if (
      this.selectedCharacter() &&
      !characters.some((character) => character.id === this.selectedCharacter())
    ) {
      this.selectedCharacter.set(null);
    }
    return true;
  }

  private clearUnavailableDefault(): void {
    this.preferredCharacter.set(null);
    try {
      localStorage.removeItem(DEFAULT_CHARACTER_STORAGE_KEY);
      this.defaultCharacterError.set(null);
    } catch {
      this.defaultCharacterError.set(
        'The saved default character is unavailable and could not be cleared.',
      );
    }
  }

  failCharacterListRequest(request: number): boolean {
    if (request !== this.characterListRequest) return false;
    this.characterListError.set('Characters could not be loaded. Try again.');
    return true;
  }

  setUnsavedEdits(hasUnsavedEdits: boolean): void {
    this.unsavedEdits.set(hasUnsavedEdits);
  }
}
