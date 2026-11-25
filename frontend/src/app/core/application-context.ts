import { Injectable, signal } from '@angular/core';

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
  readonly characters = signal<Array<{ id: string; name: string }>>([]);
  private readonly unsavedEdits = signal(false);
  readonly hasUnsavedEdits = this.unsavedEdits.asReadonly();

  selectCharacter(id: string | null): void {
    this.selectedCharacter.set(id);
  }

  setMarket(market: { region: string; ruleset: string; faction: string }): void {
    this.selectedMarket.set(market);
  }

  setCharacters(characters: Array<{ id: string; name: string }>): void {
    this.characters.set(characters);
  }

  setUnsavedEdits(hasUnsavedEdits: boolean): void {
    this.unsavedEdits.set(hasUnsavedEdits);
  }
}
