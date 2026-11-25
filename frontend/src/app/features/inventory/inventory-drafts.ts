import { Injectable } from '@angular/core';

export interface InventoryDraft {
  readonly itemId: number;
  readonly quantity: number | null;
}

@Injectable({ providedIn: 'root' })
export class InventoryDrafts {
  private readonly drafts = new Map<string, Map<number, number | null>>();

  get(characterId: string, itemId: number): { exists: boolean; quantity: number | null } {
    const characterDrafts = this.drafts.get(characterId);
    return {
      exists: characterDrafts?.has(itemId) ?? false,
      quantity: characterDrafts?.get(itemId) ?? null,
    };
  }

  forCharacter(characterId: string): InventoryDraft[] {
    return Array.from(this.drafts.get(characterId) ?? [], ([itemId, quantity]) => ({
      itemId,
      quantity,
    }));
  }

  set(characterId: string, itemId: number, quantity: number | null): void {
    const characterDrafts = this.drafts.get(characterId) ?? new Map<number, number | null>();
    characterDrafts.set(itemId, quantity);
    this.drafts.set(characterId, characterDrafts);
  }

  remove(characterId: string, itemId: number): void {
    const characterDrafts = this.drafts.get(characterId);
    characterDrafts?.delete(itemId);
    if (characterDrafts?.size === 0) {
      this.drafts.delete(characterId);
    }
  }

  clear(characterId: string): void {
    this.drafts.delete(characterId);
  }
}
