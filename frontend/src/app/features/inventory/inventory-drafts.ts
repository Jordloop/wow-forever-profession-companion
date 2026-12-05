import { Injectable, inject, signal } from '@angular/core';
import { ApplicationContext } from '../../core/application-context';

export interface InventoryDraft {
  readonly itemId: number;
  readonly quantity: number | null;
  readonly revision: number;
  readonly itemName?: string;
  readonly removal?: true;
  readonly beforeRemoval?: InventoryDraft | null;
}

@Injectable({ providedIn: 'root' })
export class InventoryDrafts {
  private readonly drafts = new Map<string, Map<number, InventoryDraft>>();
  private readonly pendingSingles = signal(new Map<string, Set<number>>());
  private readonly pendingBulk = signal(new Set<string>());
  private readonly savedVersions = signal(new Map<string, number>());
  private readonly totalsVersion = signal(0);
  private readonly context = inject(ApplicationContext);
  private revision = 0;

  get(characterId: string, itemId: number): InventoryDraft | null {
    return this.drafts.get(characterId)?.get(itemId) ?? null;
  }

  forCharacter(characterId: string): InventoryDraft[] {
    return Array.from(this.drafts.get(characterId)?.values() ?? []);
  }

  set(characterId: string, itemId: number, quantity: number | null, itemName?: string): void {
    const characterDrafts = this.drafts.get(characterId) ?? new Map<number, InventoryDraft>();
    const existing = characterDrafts.get(itemId);
    characterDrafts.set(itemId, {
      itemId,
      quantity,
      revision: ++this.revision,
      itemName: itemName ?? existing?.itemName,
    });
    this.drafts.set(characterId, characterDrafts);
    this.syncUnsavedState();
  }

  markRemoval(characterId: string, itemId: number, quantity: number | null): void {
    const previous = this.get(characterId, itemId);
    if (previous?.removal) return;
    const characterDrafts = this.drafts.get(characterId) ?? new Map<number, InventoryDraft>();
    characterDrafts.set(itemId, {
      itemId,
      quantity,
      revision: ++this.revision,
      itemName: previous?.itemName,
      removal: true,
      beforeRemoval: previous,
    });
    this.drafts.set(characterId, characterDrafts);
    this.syncUnsavedState();
  }

  undoRemoval(characterId: string, itemId: number): void {
    const draft = this.get(characterId, itemId);
    if (!draft?.removal) return;
    if (draft.beforeRemoval) {
      this.set(characterId, itemId, draft.beforeRemoval.quantity, draft.beforeRemoval.itemName);
    } else {
      this.removeIfUnchanged(characterId, itemId, draft.revision);
    }
  }

  removeIfUnchanged(characterId: string, itemId: number, revision: number): boolean {
    const characterDrafts = this.drafts.get(characterId);
    if (characterDrafts?.get(itemId)?.revision !== revision) return false;
    characterDrafts.delete(itemId);
    if (characterDrafts.size === 0) this.drafts.delete(characterId);
    this.syncUnsavedState();
    return true;
  }

  clear(characterId: string): boolean {
    if (this.hasPendingSave(characterId)) return false;
    this.drafts.delete(characterId);
    this.syncUnsavedState();
    return true;
  }

  isSingleSaving(characterId: string, itemId: number): boolean {
    return this.pendingSingles().get(characterId)?.has(itemId) ?? false;
  }

  hasSingleSaving(characterId: string): boolean {
    return (this.pendingSingles().get(characterId)?.size ?? 0) > 0;
  }

  isBulkSaving(characterId: string): boolean {
    return this.pendingBulk().has(characterId);
  }

  hasPendingSave(characterId: string): boolean {
    return this.isBulkSaving(characterId) || this.hasSingleSaving(characterId);
  }

  beginSingleSave(characterId: string, itemId: number): boolean {
    if (this.isBulkSaving(characterId) || this.isSingleSaving(characterId, itemId)) return false;
    const pending = new Map(this.pendingSingles());
    const itemIds = new Set(pending.get(characterId) ?? []);
    itemIds.add(itemId);
    pending.set(characterId, itemIds);
    this.pendingSingles.set(pending);
    this.syncUnsavedState();
    return true;
  }

  endSingleSave(characterId: string, itemId: number): void {
    const pending = new Map(this.pendingSingles());
    const itemIds = new Set(pending.get(characterId) ?? []);
    itemIds.delete(itemId);
    if (itemIds.size === 0) pending.delete(characterId);
    else pending.set(characterId, itemIds);
    this.pendingSingles.set(pending);
    this.syncUnsavedState();
  }

  beginBulkSave(characterId: string): boolean {
    if (this.isBulkSaving(characterId) || this.hasSingleSaving(characterId)) return false;
    const pending = new Set(this.pendingBulk());
    pending.add(characterId);
    this.pendingBulk.set(pending);
    this.syncUnsavedState();
    return true;
  }

  endBulkSave(characterId: string): void {
    const pending = new Set(this.pendingBulk());
    pending.delete(characterId);
    this.pendingBulk.set(pending);
    this.syncUnsavedState();
  }

  markSaved(characterId: string): void {
    const versions = new Map(this.savedVersions());
    versions.set(characterId, (versions.get(characterId) ?? 0) + 1);
    this.savedVersions.set(versions);
    this.totalsVersion.update((version) => version + 1);
  }

  savedVersionFor(characterId: string | null): number {
    return characterId ? (this.savedVersions().get(characterId) ?? 0) : 0;
  }

  inventoryTotalsVersion(): number {
    return this.totalsVersion();
  }

  hasUnsavedWork(): boolean {
    return (
      this.drafts.size > 0 ||
      this.pendingBulk().size > 0 ||
      Array.from(this.pendingSingles().values()).some((items) => items.size > 0)
    );
  }

  private syncUnsavedState(): void {
    this.context.setUnsavedEdits(this.hasUnsavedWork());
  }
}
