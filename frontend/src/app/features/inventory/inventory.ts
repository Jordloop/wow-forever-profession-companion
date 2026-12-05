import { CommonModule, DOCUMENT } from '@angular/common';
import {
  Component,
  ElementRef,
  Injector,
  QueryList,
  ViewChild,
  ViewChildren,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';
import { ApiService, CatalogItem, Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import {
  SourceAttribution,
  sourceAttribution,
  sourceAttributionForSources,
} from '../../shared/source-attribution';
import { InventoryDrafts } from './inventory-drafts';
import { formatDateTime, formatMissing } from '../../shared/formatting';

type InventoryEntry = NonNullable<Character['inventory']>[number];

@Component({
  selector: 'app-inventory-page',
  imports: [CommonModule, FormsModule, SourceAttribution],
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
          <app-source-attribution
            label="Catalog name source:"
            [sources]="attributionForProvider(saveErrorItem()?.sourceProvider)"
          />
          <small>Your unsaved edits are retained. Correct the values or retry the save.</small>
        </section>
      }
      @if (saveMessage()) {
        <div class="notice success" role="status">
          {{ saveMessage() }}
          <app-source-attribution
            label="Catalog name source:"
            [sources]="attributionForProvider(saveMessageItem()?.sourceProvider)"
          />
        </div>
      }
      @if (draftCount() > 0) {
        <section class="notice" role="status">
          {{ draftCount() }} unsaved inventory edit{{ draftCount() === 1 ? '' : 's' }} for
          {{ selectedCharacterName() }} remain in memory while this app is open. Reloading or
          closing this tab discards them; the browser will warn before either action.
          <button
            type="button"
            [disabled]="hasPendingSave() || inventoryError() !== ''"
            (click)="saveBulk()"
          >
            Save all
          </button>
          <button
            type="button"
            [disabled]="hasPendingSave() || inventoryError() !== ''"
            (click)="discardEdits()"
          >
            Discard edits
          </button>
        </section>
      }
      <section class="panel">
        <div class="line">
          <h2>{{ selectedCharacterName() }} holdings</h2>
          <button
            type="button"
            [disabled]="isBulkSaving() || inventoryLoading() || inventoryError() !== ''"
            (click)="bulkEditing.set(!bulkEditing())"
          >
            {{ bulkEditing() ? 'Stop editing' : 'Bulk edit' }}
          </button>
        </div>
        <p class="muted">Edit a quantity and press Enter to save; blank means unknown.</p>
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
        <app-source-attribution label="Catalog names source:" [sources]="catalogAttribution()" />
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
                    <th scope="row">
                      {{ item.name }}
                      <app-source-attribution
                        label="Catalog name source:"
                        [sources]="attributionForProvider(item.sourceProvider)"
                        [providerSources]="item.sources ?? []"
                      />
                    </th>
                    <td>
                      @if (bulkEditing()) {
                        <input
                          [attr.aria-label]="item.name + ' quantity'"
                          type="number"
                          min="0"
                          step="1"
                          placeholder="--"
                          [ngModel]="quantityFor(item.id)"
                          (ngModelChange)="editItem(item.id, $event)"
                          [disabled]="isBulkSaving()"
                        />
                      } @else if (editingItemId() === item.id) {
                        <input
                          [attr.aria-label]="item.name + ' quantity (blank means unknown)'"
                          type="number"
                          min="0"
                          step="1"
                          placeholder="--"
                          #inlineQuantity
                          [ngModel]="quantity"
                          (ngModelChange)="editSelectedQuantity($event)"
                          (keydown.enter)="save()"
                          [disabled]="isSingleSaving() || isBulkSaving()"
                        />
                        <button
                          type="button"
                          (click)="save()"
                          [disabled]="hasPendingSave() || !isValidQuantity(quantity)"
                        >
                          Save
                        </button>
                      } @else {
                        <button
                          type="button"
                          class="quantity"
                          #quantityButton
                          [attr.data-item-id]="item.id"
                          [attr.aria-label]="'Edit ' + item.name + ' quantity'"
                          (click)="startEditing(item)"
                          [disabled]="
                            inventoryLoading() || inventoryError() !== '' || hasPendingSave()
                          "
                        >
                          {{ displayQuantity(quantityFor(item.id)) }}
                        </button>
                      }
                    </td>
                    <td>
                      @if (lastUpdated(item.id); as updatedAt) {
                        <time [attr.datetime]="updatedAt" [title]="updatedAt">
                          {{ dateTime(updatedAt) }}
                        </time>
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
              [disabled]="hasPendingSave() || inventoryError() !== '' || draftCount() === 0"
              (click)="saveBulk()"
            >
              {{ isBulkSaving() ? 'Saving…' : 'Save all changes' }}
            </button>
            <button
              type="button"
              [disabled]="hasPendingSave() || inventoryError() !== ''"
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
                  @for (character of context.characters(); track character.id) {
                    <th scope="col">{{ character.name }}</th>
                  }
                  <th scope="col">Known quantity subtotal</th>
                  <th scope="col">Characters recorded</th>
                  <th scope="col">Completeness</th>
                </tr>
              </thead>
              <tbody>
                @for (total of totals(); track total.itemId) {
                  <tr>
                    <th scope="row">
                      {{ total.name }}
                      <app-source-attribution
                        label="Catalog name source:"
                        [sources]="attributionForProvider(total.itemSourceProvider)"
                      />
                    </th>
                    @for (character of context.characters(); track character.id) {
                      <td>{{ displayQuantity(holdingFor(total, character.id)) }}</td>
                    }
                    <td>{{ formatMissing(total.recordedTotal) }}</td>
                    <td>
                      {{ total.knownCharacterCount }} / {{ total.totalCharacterCount }} known ({{
                        total.characterCount
                      }}
                      recorded)
                    </td>
                    <td>
                      {{
                        total.hasUnknown ? 'Incomplete: quantities missing or unknown' : 'Complete'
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
      .quantity {
        color: var(--accent);
        background: transparent;
        border: 0;
        padding: 0;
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
  @ViewChild('inlineQuantity')
  set inlineQuantity(input: ElementRef<HTMLInputElement> | undefined) {
    input?.nativeElement.focus();
  }

  @ViewChildren('quantityButton') private quantityButtons!: QueryList<
    ElementRef<HTMLButtonElement>
  >;
  readonly workspace = workspaces.find((workspace) => workspace.path === 'inventory')!;
  readonly context = inject(ApplicationContext);
  readonly dateTime = formatDateTime;
  private readonly injector = inject(Injector);
  private readonly document = inject(DOCUMENT);
  private readonly api = inject(ApiService);
  private readonly drafts = inject(InventoryDrafts);
  readonly items = signal<CatalogItem[]>([]);
  readonly inventory = signal<InventoryEntry[]>([]);
  readonly totals = signal<
    Array<{
      itemId: number;
      name: string;
      itemSourceProvider?: string | null;
      characterCount: number;
      recordedTotal: number | null;
      hasUnknown: boolean;
      knownCharacterCount: number;
      totalCharacterCount: number;
      holdings: Array<{ characterId: string; quantity: number | null }>;
    }>
  >([]);
  readonly itemsLoading = signal(true);
  readonly inventoryLoading = signal(false);
  readonly bulkEditing = signal(false);
  readonly editingItemId = signal<number | null>(null);
  readonly itemsError = signal('');
  readonly inventoryError = signal('');
  readonly totalsError = signal('');
  readonly saveError = signal('');
  readonly saveMessage = signal('');
  readonly saveMessageItem = signal<CatalogItem | null>(null);
  readonly saveErrorItem = signal<CatalogItem | null>(null);
  readonly attributionForProvider = sourceAttribution;
  readonly catalogAttribution = computed(() =>
    sourceAttributionForSources(this.items().map((item) => ({ provider: item.sourceProvider }))),
  );
  selectedItem: CatalogItem | null = null;
  itemToAdd: CatalogItem | null = null;
  quantity: number | null = null;
  private characterRequest = 0;
  private totalsRequest = 0;
  private visibleCharacterId: string | null = null;
  private pendingFocusItemId: number | null = null;

  constructor() {
    this.loadItems();
    effect(() => {
      const characterId = this.context.characterId();
      this.drafts.savedVersionFor(characterId);
      this.loadCharacterInventory(characterId);
    });
    effect(() => {
      this.drafts.inventoryTotalsVersion();
      this.context.characters();
      this.loadTotals();
    });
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

  startEditing(item: CatalogItem): void {
    this.selectItem(item);
    this.editingItemId.set(item.id);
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
    if (!characterId || !item || this.inventoryLoading() || this.inventoryError()) return;
    this.saveErrorItem.set(null);
    if (!this.isValidQuantity(quantity)) {
      this.saveError.set('Enter a nonnegative whole quantity or leave it blank for unknown.');
      return;
    }

    if (!this.drafts.get(characterId, item.id)) {
      this.drafts.set(characterId, item.id, quantity);
    }
    const submittedDraft = this.drafts.get(characterId, item.id);
    if (!submittedDraft || !this.drafts.beginSingleSave(characterId, item.id)) return;
    this.saveError.set('');
    this.saveMessage.set('');
    this.api
      .setInventory(characterId, item.id, submittedDraft.quantity)
      .pipe(finalize(() => this.drafts.endSingleSave(characterId, item.id)))
      .subscribe({
        next: () => {
          this.drafts.removeIfUnchanged(characterId, item.id, submittedDraft.revision);
          this.drafts.markSaved(characterId);
          if (this.context.characterId() === characterId && this.selectedItem?.id === item.id) {
            this.saveMessage.set(`${item.name} quantity saved.`);
            this.saveMessageItem.set(item);
            if (!this.drafts.get(characterId, item.id)) {
              if (this.editingItemId() === item.id) this.pendingFocusItemId = item.id;
              this.editingItemId.set(null);
            }
          }
        },
        error: () => {
          if (this.context.characterId() === characterId && this.selectedItem?.id === item.id) {
            this.saveError.set(`Could not save ${item.name}.`);
            this.saveErrorItem.set(item);
          }
        },
      });
  }

  saveBulk(): void {
    const characterId = this.context.characterId();
    if (!characterId || this.inventoryLoading() || this.inventoryError()) return;
    this.saveErrorItem.set(null);
    this.saveMessageItem.set(null);
    const submittedDrafts = this.drafts.forCharacter(characterId);
    if (submittedDrafts.length === 0) return;
    if (submittedDrafts.some((update) => !this.isValidQuantity(update.quantity))) {
      this.saveError.set('Enter nonnegative whole quantities or leave them blank for unknown.');
      return;
    }
    if (!this.drafts.beginBulkSave(characterId)) return;

    this.saveError.set('');
    this.saveMessage.set('');
    const updates = submittedDrafts.map(({ itemId, quantity }) => ({ itemId, quantity }));
    this.api
      .setInventoryBulk(characterId, updates)
      .pipe(finalize(() => this.drafts.endBulkSave(characterId)))
      .subscribe({
        next: () => {
          submittedDrafts.forEach((update) =>
            this.drafts.removeIfUnchanged(characterId, update.itemId, update.revision),
          );
          this.drafts.markSaved(characterId);
          if (this.context.characterId() === characterId) {
            this.bulkEditing.set(this.draftCount() > 0);
            this.saveMessage.set(
              `${submittedDrafts.length} inventory item${submittedDrafts.length === 1 ? '' : 's'} saved.`,
            );
            this.syncSelectedQuantity();
          }
        },
        error: () => {
          if (this.context.characterId() === characterId) {
            this.saveError.set('Could not save the inventory changes.');
          }
        },
      });
  }

  discardEdits(): void {
    const characterId = this.context.characterId();
    if (!characterId || this.drafts.hasPendingSave(characterId)) return;
    if (this.drafts.forCharacter(characterId).length === 0) {
      this.bulkEditing.set(false);
      this.editingItemId.set(null);
      return;
    }
    if (!confirm('Discard unsaved inventory edits for this character?')) return;
    if (!this.drafts.clear(characterId)) return;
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
    if (draft) return draft.quantity;
    return this.inventoryEntry(itemId)?.quantity ?? null;
  }

  lastUpdated(itemId: number): string | null {
    return this.inventoryEntry(itemId)?.updatedAt ?? null;
  }

  hasDraft(itemId: number): boolean {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.get(characterId, itemId) !== null : false;
  }

  draftCount(): number {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.forCharacter(characterId).length : 0;
  }

  isSingleSaving(): boolean {
    const characterId = this.context.characterId();
    return characterId && this.selectedItem
      ? this.drafts.isSingleSaving(characterId, this.selectedItem.id)
      : false;
  }

  isBulkSaving(): boolean {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.isBulkSaving(characterId) : false;
  }

  hasPendingSave(): boolean {
    const characterId = this.context.characterId();
    return characterId ? this.drafts.hasPendingSave(characterId) : false;
  }

  selectedCharacterName(): string {
    const characterId = this.context.characterId();
    return (
      this.characters().find((character) => character.id === characterId)?.name ?? 'this character'
    );
  }

  displayQuantity(quantity: number | null): string {
    return formatMissing(quantity);
  }

  readonly formatMissing = formatMissing;

  holdingFor(
    total: { holdings: Array<{ characterId: string; quantity: number | null }> },
    characterId: string,
  ): number | null {
    return total.holdings.find((holding) => holding.characterId === characterId)?.quantity ?? null;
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
    if (characterChanged) {
      this.bulkEditing.set(false);
      this.editingItemId.set(null);
      this.pendingFocusItemId = null;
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
        if (characterChanged) this.bulkEditing.set(this.draftCount() > 0);
        const focusItemId = this.pendingFocusItemId;
        this.pendingFocusItemId = null;
        if (focusItemId !== null) {
          afterNextRender(
            () => {
              if (this.document.activeElement === this.document.body) {
                this.quantityButtons
                  .find((button) => button.nativeElement.dataset['itemId'] === String(focusItemId))
                  ?.nativeElement.focus();
              }
            },
            { injector: this.injector },
          );
        }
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
}
