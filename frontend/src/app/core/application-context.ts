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
  readonly characterListError = signal<string | null>(null);
  private readonly unsavedEdits = signal(false);
  readonly hasUnsavedEdits = this.unsavedEdits.asReadonly();
  private characterListRequest = 0;

  selectCharacter(id: string | null): void {
    this.selectedCharacter.set(id);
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
    if (
      this.selectedCharacter() &&
      !characters.some((character) => character.id === this.selectedCharacter())
    ) {
      this.selectedCharacter.set(null);
    }
    return true;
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
