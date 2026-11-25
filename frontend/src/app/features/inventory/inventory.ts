import { CommonModule } from '@angular/common';
import { Component, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiService, CatalogItem, Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { InventoryDrafts } from './inventory-drafts';

type InventoryEntry = NonNullable<Character['inventory']>[number];

@Component({
  selector: 'app-inventory-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">Select a character for inventory editing.</section>
    } @else {
      @if (inventoryLoading()) {
        <p role="status">Loading inventory for the selected character…</p>
      }
      @if (inventoryError()) {
        <section class="notice error" role="alert">
          <p>{{ inventoryError() }}</p>
          <button type="button" (click)="reloadInventory()">Try again</button>
        </section>
      }
      @if (itemsError()) {
        <section class="notice error" role="alert">
          <p>{{ itemsError() }}</p>
          <button type="button" (click)="loadItems()">Reload catalog</button>
        </section>
      }
      @if (saveError()) {
        <section class="notice error" role="alert">
          <p>{{ saveError() }}</p>
          <small>Your unsaved edits are retained. Correct the values or retry the save.</small>
        </section>
      }
      @if (saveMessage()) {
        <p class="notice success" role="status">{{ saveMessage() }}</p>
      }
      @if (draftCount() > 0) {
        <section class="notice" role="status">
          {{ draftCount() }} unsaved inventory edit{{ draftCount() === 1 ? '' : 's' }} for
          {{ selectedCharacterName() }} are retained on this device.
          <button
            type="button"
            [disabled]="bulkSaving() || inventoryError() !== ''"
            (click)="saveBulk()"
          >
            Save all
          </button>
          <button
            type="button"
            [disabled]="bulkSaving() || inventoryError() !== ''"
            (click)="discardEdits()"
          >
            Discard edits
          </button>
        </section>
      }
      <section class="panel">
        <h2>Single item quantity</h2>
        <label>
          Item
          <select
            aria-label="Inventory item"
            [ngModel]="selectedItem"
            (ngModelChange)="selectItem($event)"
            [disabled]="
              itemsLoading() || inventoryLoading() || inventoryError() !== '' || singleSaving()
            "
          >
            @for (item of items(); track item.id) {
              <option [ngValue]="item">{{ item.name }}</option>
            }
          </select>
        </label>
        @if (selectedItem; as item) {
          <label>
            Quantity (blank means unknown)
            <input
              aria-label="Quantity (blank means unknown)"
              type="number"
              min="0"
              step="1"
              placeholder="Unknown"
              [ngModel]="quantity"
              (ngModelChange)="editSelectedQuantity($event)"
              [disabled]="inventoryLoading() || inventoryError() !== '' || singleSaving()"
            />
          </label>
          @if (lastUpdated(item.id); as updatedAt) {
            <p class="muted">
              Last saved {{ updatedAt | date: 'medium' }}
              @if (hasDraft(item.id)) {
                · unsaved change
              }
            </p>
          } @else {
            <p class="muted">No quantity has been recorded for this character and item.</p>
          }
          <button
            type="button"
            [disabled]="
              inventoryLoading() ||
              inventoryError() !== '' ||
              singleSaving() ||
              bulkSaving() ||
              !isValidQuantity(quantity)
            "
            (click)="save()"
          >
            {{ singleSaving() ? 'Saving…' : 'Save quantity' }}
          </button>
          <button
            type="button"
            [disabled]="
              inventoryLoading() || inventoryError() !== '' || singleSaving() || bulkSaving()
            "
            (click)="setUnknown()"
          >
            Set unknown
          </button>
        }
      </section>
      <section class="panel">
        <div class="line">
          <h2>Character holdings</h2>
          <button
            type="button"
            [disabled]="bulkSaving() || inventoryLoading() || inventoryError() !== ''"
            (click)="bulkEditing.set(!bulkEditing())"
          >
            {{ bulkEditing() ? 'Stop editing' : 'Bulk edit' }}
          </button>
        </div>
        <label>
          Add item
          <select
            aria-label="Add inventory item"
            [ngModel]="itemToAdd"
            (ngModelChange)="itemToAdd = $event"
            [disabled]="inventoryLoading() || inventoryError() !== '' || itemsLoading()"
          >
            <option [ngValue]="null">Choose a catalog item</option>
            @for (item of items(); track item.id) {
              <option [ngValue]="item">{{ item.name }}</option>
            }
          </select>
        </label>
        <button
          type="button"
          [disabled]="!itemToAdd || inventoryLoading() || inventoryError() !== ''"
          (click)="addItem()"
        >
          Add item
        </button>
        @if (visibleItems().length === 0) {
          <p class="muted">No items are recorded. Add an item to begin tracking quantities.</p>
        } @else {
          <div class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th scope="col">Item</th>
                  <th scope="col">Quantity</th>
                  <th scope="col">Updated</th>
                </tr>
              </thead>
              <tbody>
                @for (item of visibleItems(); track item.id) {
                  <tr>
                    <th scope="row">{{ item.name }}</th>
                    <td>
                      @if (bulkEditing()) {
                        <input
                          [attr.aria-label]="item.name + ' quantity'"
                          type="number"
                          min="0"
                          step="1"
                          placeholder="Unknown"
                          [ngModel]="quantityFor(item.id)"
                          (ngModelChange)="editItem(item.id, $event)"
                          [disabled]="bulkSaving()"
                        />
                      } @else {
                        {{ displayQuantity(quantityFor(item.id)) }}
                      }
                    </td>
                    <td>
                      @if (lastUpdated(item.id); as updatedAt) {
                        <time [attr.datetime]="updatedAt">{{ updatedAt | date: 'medium' }}</time>
                        @if (hasDraft(item.id)) {
                          <span class="muted"> · unsaved</span>
                        }
                      } @else {
                        <span class="muted">Not saved</span>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
        @if (bulkEditing()) {
          <div class="actions">
            <button
              type="button"
              [disabled]="bulkSaving() || inventoryError() !== '' || draftCount() === 0"
              (click)="saveBulk()"
            >
              {{ bulkSaving() ? 'Saving…' : 'Save all changes' }}
            </button>
            <button
              type="button"
              [disabled]="bulkSaving() || inventoryError() !== ''"
              (click)="discardEdits()"
            >
              Cancel edits
            </button>
          </div>
        }
      </section>
      <section class="panel">
        <h2>Recorded totals across characters</h2>
        @if (totalsError()) {
          <p role="alert">{{ totalsError() }}</p>
          <button type="button" (click)="loadTotals()">Reload totals</button>
        } @else if (totals().length === 0) {
          <p class="muted">No recorded inventory totals.</p>
        } @else {
          <div class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th scope="col">Item</th>
                  <th scope="col">Known quantity subtotal</th>
                  <th scope="col">Characters recorded</th>
                  <th scope="col">Completeness</th>
                </tr>
              </thead>
              <tbody>
                @for (total of totals(); track total.itemId) {
                  <tr>
                    <th scope="row">{{ total.name }}</th>
                    <td>{{ total.recordedTotal == null ? 'Unknown' : total.recordedTotal }}</td>
                    <td>{{ total.characterCount }}</td>
                    <td>
                      {{
                        total.hasUnknown ? 'Incomplete: some quantities are unknown' : 'Complete'
                      }}
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      </section>
    }
  `,
  styles: [
    `
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 12px;
        margin: 10px 0;
      }
      .line,
      .actions {
        display: flex;
        align-items: center;
        gap: 8px;
        flex-wrap: wrap;
      }
      .line h2 {
        margin-right: auto;
      }
      label {
        display: block;
        margin: 8px 0;
      }
      input,
      select {
        margin-left: 8px;
      }
      input[type='number'] {
        width: 120px;
      }
      .table-scroll {
        max-height: 55vh;
        overflow: auto;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        text-align: left;
      }
      th,
      td {
        padding: 8px;
        border-bottom: 1px solid var(--border);
      }
      .muted {
        color: var(--muted);
      }
      .notice {
        padding: 10px;
        border-left: 3px solid var(--accent);
        background: var(--control);
      }
      .notice.error {
        border-color: #df8d8d;
      }
      .notice.success {
        border-color: #8fc9a2;
      }
    `,
  ],
})
export class InventoryPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'inventory')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  private readonly drafts = inject(InventoryDrafts);
  readonly items = signal<CatalogItem[]>([]);
  readonly inventory = signal<InventoryEntry[]>([]);
  readonly totals = signal<
    Array<{
      itemId: number;
      name: string;
      characterCount: number;
      recordedTotal: number | null;
      hasUnknown: boolean;
    }>
  >([]);
  readonly itemsLoading = signal(true);
  readonly inventoryLoading = signal(false);
  readonly singleSaving = signal(false);
  readonly bulkSaving = signal(false);
  readonly bulkEditing = signal(false);
  readonly itemsError = signal('');
  readonly inventoryError = signal('');
  readonly totalsError = signal('');
  readonly saveError = signal('');
  readonly saveMessage = signal('');
  selectedItem: CatalogItem | null = null;
  itemToAdd: CatalogItem | null = null;
  quantity: number | null = null;
  private characterRequest = 0;
  private totalsRequest = 0;
  private visibleCharacterId: string | null = null;

  constructor() {
    this.loadItems();
    this.loadTotals();
    effect(() => this.loadCharacterInventory(this.context.characterId()));
  }

  loadItems(): void {
    this.itemsLoading.set(true);
    this.itemsError.set('');
    this.api.items().subscribe({
      next: (value) => {
        this.items.set(value);
        this.selectedItem ??= value[0] ?? null;
        this.itemsLoading.set(false);
        this.syncSelectedQuantity();
      },
      error: () => {
        this.itemsError.set('The item catalog could not be loaded.');
        this.itemsLoading.set(false);
      },
    });
  }

  loadTotals(): void {
    const request = ++this.totalsRequest;
    this.totalsError.set('');
    this.api.inventoryTotals().subscribe({
      next: (value) => {
        if (request === this.totalsRequest) this.totals.set(value);
      },
      error: () => {
        if (request === this.totalsRequest) {
          this.totalsError.set('Inventory totals could not be loaded.');
        }
      },
    });
  }

  reloadInventory(): void {
    this.loadCharacterInventory(this.context.characterId());
  }

  selectItem(item: CatalogItem | null): void {
    this.selectedItem = item;
    this.syncSelectedQuantity();
  }

  editSelectedQuantity(quantity: number | null): void {
    this.quantity = quantity;
    const characterId = this.context.characterId();
    if (characterId && this.selectedItem) {
      this.drafts.set(characterId, this.selectedItem.id, quantity);
      this.saveError.set('');
      this.saveMessage.set('');
    }
  }

  editItem(itemId: number, quantity: number | null): void {
    const characterId = this.context.characterId();
    if (characterId) {
      this.drafts.set(characterId, itemId, quantity);
      if (this.selectedItem?.id === itemId) this.quantity = quantity;
      this.saveError.set('');
      this.saveMessage.set('');
    }
  }

  addItem(): void {
    const characterId = this.context.characterId();
    if (!characterId || !this.itemToAdd || this.inventoryError()) return;
    if (!this.hasDraft(this.itemToAdd.id) && !this.inventoryEntry(this.itemToAdd.id)) {
      this.drafts.set(characterId, this.itemToAdd.id, null);
    }
    this.selectItem(this.itemToAdd);
    this.bulkEditing.set(true);
    this.saveMessage.set('');
  }

  save(): void {
    const characterId = this.context.characterId();
    const item = this.selectedItem;
    const quantity = this.quantity;
    if (
      !characterId ||
      !item ||
      this.inventoryLoading() ||
      this.inventoryError() ||
      this.singleSaving() ||
      this.bulkSaving()
    )
      return;
    if (!this.isValidQuantity(quantity)) {
      this.saveError.set('Enter a nonnegative whole quantity or leave it blank for unknown.');
      return;
    }

    this.singleSaving.set(true);
    this.saveError.set('');
    this.saveMessage.set('');
    this.api.setInventory(characterId, item.id, quantity).subscribe({
      next: () => {
        this.drafts.remove(characterId, item.id);
        this.singleSaving.set(false);
        if (this.context.characterId() === characterId && this.selectedItem?.id === item.id) {
          this.saveMessage.set(`${item.name} quantity saved.`);
        }
        this.refreshAfterSave(characterId);
      },
      error: () => {
        this.singleSaving.set(false);
        if (this.context.characterId() === characterId && this.selectedItem?.id === item.id) {
          this.saveError.set(`Could not save ${item.name}.`);
        }
      },
    });
  }

  setUnknown(): void {
    this.editSelectedQuantity(null);
    this.save();
  }

  saveBulk(): void {
    const characterId = this.context.characterId();
    if (
      !characterId ||
      this.inventoryLoading() ||
      this.inventoryError() ||
      this.bulkSaving() ||
      this.singleSaving()
    )
      return;
    const updates = this.drafts.forCharacter(characterId);
    if (updates.length === 0) return;
    if (updates.some((update) => !this.isValidQuantity(update.quantity))) {
      this.saveError.set('Enter nonnegative whole quantities or leave them blank for unknown.');
      return;
    }

    this.bulkSaving.set(true);
    this.saveError.set('');
    this.saveMessage.set('');
    this.api.setInventoryBulk(characterId, updates).subscribe({
      next: () => {
        updates.forEach((update) => this.drafts.remove(characterId, update.itemId));
        this.bulkSaving.set(false);
        if (this.context.characterId() === characterId) {
          this.bulkEditing.set(false);
          this.saveMessage.set(
            `${updates.length} inventory item${updates.length === 1 ? '' : 's'} saved.`,
          );
          this.syncSelectedQuantity();
        }
        this.refreshAfterSave(characterId);
      },
      error: () => {
        this.bulkSaving.set(false);
        if (this.context.characterId() === characterId) {
          this.saveError.set('Could not save the inventory changes.');
        }
      },
    });
  }

  discardEdits(): void {
    const characterId = this.context.characterId();
    if (!characterId || this.bulkSaving()) return;
    if (this.drafts.forCharacter(characterId).length === 0) {
      this.bulkEditing.set(false);
      return;
    }
    if (!confirm('Discard unsaved inventory edits for this character?')) return;
    this.drafts.clear(characterId);
    this.bulkEditing.set(false);
    this.saveError.set('');
    this.saveMessage.set('');
    this.syncSelectedQuantity();
  }

  visibleItems(): CatalogItem[] {
    const characterId = this.context.characterId();
    if (!characterId) return [];
    const itemIds = new Set([
      ...this.inventory().map((entry) => entry.itemId),
      ...this.drafts.forCharacter(characterId).map((draft) => draft.itemId),
    ]);
    return this.items().filter((item) => itemIds.has(item.id));
  }

  quantityFor(itemId: number): number | null {
    const characterId = this.context.characterId();
    if (!characterId) return null;
    const draft = this.drafts.get(characterId, itemId);
    if (draft.exists) return draft.quantity;
    return this.inventoryEntry(itemId)?.quantity ?? null;
  }

  lastUpdated(itemId: number): string | null {
    return this.inventoryEntry(itemId)?.updatedAt ?? null;
  }

  hasDraft(itemId: number): boolean {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.get(characterId, itemId).exists : false;
  }

  draftCount(): number {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.forCharacter(characterId).length : 0;
  }

  selectedCharacterName(): string {
    const characterId = this.context.characterId();
    return (
      this.characters().find((character) => character.id === characterId)?.name ?? 'this character'
    );
  }

  displayQuantity(quantity: number | null): string {
    return quantity == null ? 'Unknown' : String(quantity);
  }

  isValidQuantity(quantity: number | null): boolean {
    return quantity == null || (Number.isInteger(quantity) && quantity >= 0);
  }

  private readonly characters = signal<Character[]>([]);

  private loadCharacterInventory(characterId: string | null): void {
    const request = ++this.characterRequest;
    const characterChanged = this.visibleCharacterId !== characterId;
    this.visibleCharacterId = characterId;
    this.inventory.set([]);
    this.quantity = null;
    this.inventoryError.set('');
    this.inventoryLoading.set(false);
    this.bulkEditing.set(false);
    if (characterChanged) {
      this.saveError.set('');
      this.saveMessage.set('');
    }
    if (!characterId) return;

    this.inventoryLoading.set(true);
    this.api.character(characterId).subscribe({
      next: (character) => {
        if (request !== this.characterRequest || this.context.characterId() !== characterId) return;
        this.characters.update((items) => [
          ...items.filter((item) => item.id !== character.id),
          character,
        ]);
        this.inventory.set(character.inventory ?? []);
        this.inventoryLoading.set(false);
        this.syncSelectedQuantity();
        this.bulkEditing.set(this.draftCount() > 0);
      },
      error: () => {
        if (request !== this.characterRequest || this.context.characterId() !== characterId) return;
        this.inventoryLoading.set(false);
        this.inventoryError.set('This character inventory could not be loaded.');
      },
    });
  }

  private inventoryEntry(itemId: number): InventoryEntry | undefined {
    return this.inventory().find((entry) => entry.itemId === itemId);
  }

  private syncSelectedQuantity(): void {
    this.quantity = this.selectedItem ? this.quantityFor(this.selectedItem.id) : null;
  }

  private refreshAfterSave(characterId: string): void {
    if (this.context.characterId() === characterId) {
      this.loadCharacterInventory(characterId);
    }
    this.loadTotals();
  }
}
