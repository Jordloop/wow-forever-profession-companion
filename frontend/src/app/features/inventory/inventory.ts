import { CommonModule, DOCUMENT } from '@angular/common';
import {
  Component,
  DestroyRef,
  ElementRef,
  Injector,
  QueryList,
  ViewChild,
  ViewChildren,
  afterNextRender,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, catchError, debounceTime, finalize, map, of, switchMap, timer } from 'rxjs';
import { ApiService, CatalogItem, Character, InventoryTotal } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';
import { InventoryDraft, InventoryDrafts } from './inventory-drafts';
import { formatCount, formatDateTime } from '../../shared/formatting';
import { freshnessStatus } from '../../shared/freshness';

type InventoryEntry = NonNullable<Character['inventory']>[number];
type InventoryItemRow = Pick<CatalogItem, 'id' | 'name'>;

const HOLDINGS_PAGE_SIZE = 25;
const TOTALS_PAGE_SIZE = 25;
const CATALOG_SUGGESTION_LIMIT = 10;

interface CatalogSearchRequest {
  query: string;
  request: number;
}

interface CatalogSearchResult {
  request: number;
  items: CatalogItem[];
  error: boolean;
}

@Component({
  selector: 'app-inventory-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">Select a character for inventory editing.</section>
    } @else {
      @if (inventoryLoading()) {
        <div class="inventory-status" role="status">
          Loading inventory for the selected character…
        </div>
      }
      @if (inventoryError()) {
        <section class="notice error" role="alert">
          <p>{{ inventoryError() }}</p>
          <button type="button" (click)="reloadInventory()">Try again</button>
        </section>
      }
      @if (saveError()) {
        <section class="notice error" role="alert">
          <p>{{ saveError() }}</p>
          <small>Your unsaved edits are retained. Correct the values or retry the save.</small>
        </section>
      }
      <section class="panel">
        <div class="line">
          <h2>{{ selectedCharacterName() }} holdings</h2>
          <div class="save-status" role="status" aria-live="polite">{{ saveMessage() }}</div>
          @if (pendingRemovalCount() > 0) {
            <span class="removal-count" role="status"
              >{{ pendingRemovalCount() }} pending removal{{
                pendingRemovalCount() === 1 ? '' : 's'
              }}</span
            >
          }
          @if (draftCount() > 0 && !bulkEditing()) {
            <span
              class="muted"
              role="status"
              [title]="
                'Unsaved edits for ' +
                selectedCharacterName() +
                ' remain in memory while this app is open. Reloading or closing this tab discards them.'
              "
            >
              {{ draftCount() }} unsaved
            </span>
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
              Discard
            </button>
          }
          @if (bulkEditing()) {
            <button type="button" [disabled]="hasPendingSave()" (click)="discardEdits()">
              Cancel
            </button>
            <button
              type="button"
              class="primary"
              [disabled]="hasPendingSave() || inventoryError() !== '' || draftCount() === 0"
              (click)="saveBulk()"
            >
              {{ isBulkSaving() ? 'Saving…' : 'Save changes' }}
            </button>
          } @else {
            <button
              type="button"
              [disabled]="hasPendingSave() || inventoryLoading() || inventoryError() !== ''"
              (click)="bulkEditing.set(true)"
            >
              Edit inventory
            </button>
          }
        </div>
        <div class="holdings-toolbar">
          <div class="add-controls">
            <div class="autocomplete">
              <label for="catalog-item-search">Add item</label>
              <input
                id="catalog-item-search"
                type="search"
                role="combobox"
                aria-autocomplete="list"
                aria-controls="catalog-item-suggestions"
                [attr.aria-expanded]="showCatalogSearchPanel()"
                [attr.aria-activedescendant]="activeSuggestionId()"
                [value]="catalogSearchTerm()"
                [disabled]="inventoryLoading() || inventoryError() !== ''"
                (input)="onCatalogSearchInput($event)"
                (keydown)="onCatalogSearchKeydown($event)"
                autocomplete="off"
                placeholder="Search items…"
              />
              @if (showCatalogSearchPanel()) {
                <div id="catalog-item-suggestions" class="suggestions">
                  @if (catalogSearchLoading()) {
                    <p role="status">Searching catalog…</p>
                  } @else if (catalogSearchError()) {
                    <p role="alert">
                      Catalog search failed.
                      <button type="button" (click)="retryCatalogSearch()">Try again</button>
                    </p>
                  } @else if (catalogSuggestions().length === 0) {
                    <p role="status">No matching items.</p>
                  } @else {
                    <div role="listbox" aria-label="Catalog item suggestions">
                      @for (item of catalogSuggestions(); track item.id; let index = $index) {
                        <button
                          type="button"
                          role="option"
                          [id]="catalogSuggestionId(index)"
                          [attr.aria-selected]="activeSuggestionIndex() === index"
                          [class.active]="activeSuggestionIndex() === index"
                          [disabled]="isItemRecorded(item.id)"
                          (mouseenter)="setActiveSuggestion(index)"
                          (click)="selectCatalogItem(item)"
                        >
                          <span>{{ item.name }}</span>
                          @if (isItemRecorded(item.id)) {
                            <span class="muted">Already recorded</span>
                          }
                        </button>
                      }
                    </div>
                  }
                </div>
              }
            </div>
            <button
              type="button"
              aria-label="Add item"
              [disabled]="
                !itemToAdd ||
                isItemRecorded(itemToAdd.id) ||
                inventoryLoading() ||
                inventoryError() !== ''
              "
              (click)="addItem()"
            >
              Add
            </button>
          </div>
          <div class="holdings-filter">
            <label for="holdings-filter">Filter holdings</label>
            <input
              id="holdings-filter"
              type="search"
              [ngModel]="holdingsFilter()"
              (ngModelChange)="setHoldingsFilter($event)"
              placeholder="Filter items…"
            />
          </div>
        </div>
        @if (filteredHoldings().length === 0) {
          <p class="muted">
            {{
              holdingsFilter().trim()
                ? 'No holdings match this filter.'
                : 'No items are recorded. Add an item to begin tracking quantities.'
            }}
          </p>
        } @else {
          <div class="table-scroll holdings-scroll">
            <table class="holdings-table">
              <colgroup>
                <col class="item-column" />
                <col class="quantity-column" />
                <col class="updated-column" />
                <col class="remove-column" />
                <col />
              </colgroup>
              <thead>
                <tr>
                  <th scope="col">Item</th>
                  <th scope="col">Quantity</th>
                  <th scope="col">Updated</th>
                  <th scope="col">{{ bulkEditing() ? 'Remove' : '' }}</th>
                  <th aria-hidden="true"></th>
                </tr>
              </thead>
              <tbody>
                @for (item of visibleItems(); track item.id) {
                  <tr [class.pending-removal]="isPendingRemoval(item.id)">
                    <th scope="row" [title]="item.name">{{ item.name }}</th>
                    <td class="quantity-cell">
                      @if (bulkEditing()) {
                        <input
                          [attr.aria-label]="item.name + ' quantity'"
                          type="number"
                          min="0"
                          step="1"
                          placeholder="--"
                          [ngModel]="quantityFor(item.id)"
                          (ngModelChange)="editItem(item.id, $event)"
                          [disabled]="isBulkSaving() || isPendingRemoval(item.id)"
                        />
                      } @else if (editingItemId() === item.id) {
                        <div class="inline-editor">
                          <input
                            [attr.aria-label]="item.name + ' quantity (blank means unknown)'"
                            type="number"
                            min="0"
                            step="1"
                            placeholder="--"
                            #inlineQuantity
                            [ngModel]="quantity"
                            (ngModelChange)="editSelectedQuantity($event)"
                            (keydown)="onInlineQuantityKeydown($event)"
                            [disabled]="isSingleSaving() || isBulkSaving()"
                          />
                          <button
                            type="button"
                            (click)="save()"
                            [disabled]="hasPendingSave() || !isValidQuantity(quantity)"
                          >
                            Save
                          </button>
                        </div>
                      } @else {
                        <button
                          type="button"
                          class="quantity"
                          #quantityButton
                          [attr.data-item-id]="item.id"
                          [attr.aria-label]="'Edit ' + item.name + ' quantity'"
                          title="Edit quantity; press Enter to save or Escape to cancel. Blank means unknown."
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
                      @let updatedAt = lastUpdated(item.id);
                      @if (updatedAt) {
                        @let freshness = recordFreshness(updatedAt);
                        <time
                          [attr.datetime]="updatedAt"
                          [class.stale]="freshness === 'stale'"
                          [title]="
                            freshness === 'stale'
                              ? 'This inventory record is stale. Its quantity remains usable.'
                              : updatedAt
                          "
                        >
                          @if (freshness === 'stale') {
                            <svg
                              class="stale-icon"
                              viewBox="0 0 16 16"
                              aria-hidden="true"
                              focusable="false"
                            >
                              <circle cx="8" cy="8" r="6" />
                              <path d="M8 4.5v3.8l2.4 1.4" />
                            </svg>
                          }
                          {{ dateTime(updatedAt) }}
                          @if (freshness === 'stale') {
                            <span class="sr-only">
                              Stale inventory record. Quantity remains usable in calculations.
                            </span>
                          }
                        </time>
                        @if (hasDraft(item.id)) {
                          <span class="muted"> · unsaved</span>
                        }
                      } @else {
                        @if (hasSavedInventoryRecord(item.id)) {
                          <span class="muted">Update time unknown</span>
                        } @else {
                          <span class="muted">Not saved</span>
                        }
                      }
                    </td>
                    <td class="remove-cell">
                      @if (bulkEditing()) {
                        <button
                          type="button"
                          class="remove-control"
                          [class.undo-control]="isPendingRemoval(item.id)"
                          [attr.aria-label]="
                            (isPendingRemoval(item.id) ? 'Undo removal of ' : 'Remove ') + item.name
                          "
                          [title]="isPendingRemoval(item.id) ? 'Undo removal' : 'Mark for removal'"
                          [disabled]="hasPendingSave()"
                          (click)="toggleRemoval(item.id)"
                        >
                          @if (isPendingRemoval(item.id)) {
                            <svg viewBox="0 0 24 24" aria-hidden="true">
                              <path d="M9 7 5 11l4 4M5 11h9a5 5 0 0 1 0 10" />
                            </svg>
                          } @else {
                            <svg viewBox="0 0 24 24" aria-hidden="true">
                              <path d="M4 7h16M9 7V4h6v3m3 0-1 13H7L6 7m4 3v7m4-7v7" />
                            </svg>
                          }
                        </button>
                      }
                    </td>
                    <td aria-hidden="true"></td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <nav class="pagination" aria-label="Holdings pagination">
            <span class="muted">{{ filteredHoldings().length }} recorded items</span>
            <div class="page-controls">
              <button
                type="button"
                [disabled]="holdingsPage() === 0"
                (click)="previousHoldingsPage()"
              >
                Previous
              </button>
              <span aria-live="polite">
                Page {{ holdingsPage() + 1 }} of {{ holdingsPageCount() }}
              </span>
              <button
                type="button"
                [disabled]="holdingsPage() + 1 >= holdingsPageCount()"
                (click)="nextHoldingsPage()"
              >
                Next
              </button>
            </div>
          </nav>
        }
      </section>
      <section class="panel">
        <h2>Inventory across characters</h2>
        <div class="totals-filter">
          <label for="totals-filter">Filter items</label>
          <input
            id="totals-filter"
            type="search"
            [ngModel]="totalsFilter()"
            (ngModelChange)="setTotalsFilter($event)"
            placeholder="Filter items…"
          />
        </div>
        @if (totalsError()) {
          <p role="alert">{{ totalsError() }}</p>
          <button type="button" (click)="loadTotals()">Reload totals</button>
        } @else if (totalsLoading()) {
          <p class="muted" role="status">Loading inventory totals…</p>
        } @else if (totals().length === 0) {
          <p class="muted">
            {{
              totalsFilter().trim()
                ? 'No inventory items match this filter. 0 matching items.'
                : 'No recorded inventory totals.'
            }}
          </p>
        } @else {
          <div
            class="table-scroll totals-scroll"
            tabindex="0"
            role="region"
            aria-label="Inventory across characters table"
          >
            <table
              class="totals-table"
              [style.min-width.px]="320 + context.characters().length * 112"
            >
              <colgroup>
                <col />
                @for (character of context.characters(); track character.id) {
                  <col class="character-column" />
                }
                <col class="total-column" />
              </colgroup>
              <thead>
                <tr>
                  <th scope="col">Item</th>
                  @for (character of context.characters(); track character.id) {
                    <th scope="col" [title]="character.name">
                      <span class="character-name">{{ character.name }}</span>
                    </th>
                  }
                  <th scope="col">Total</th>
                </tr>
              </thead>
              <tbody>
                @for (total of totals(); track total.itemId) {
                  <tr>
                    <th scope="row" [title]="total.name">{{ total.name }}</th>
                    @for (character of context.characters(); track character.id) {
                      <td>{{ displayQuantity(holdingFor(total, character.id)) }}</td>
                    }
                    <td>
                      @if (total.recordedTotal !== null && total.hasUnknown) {
                        <span
                          tabindex="0"
                          [attr.aria-label]="
                            displayQuantity(total.recordedTotal) +
                            ', known subtotal; some character quantities are missing or unknown'
                          "
                          title="Known subtotal; some character quantities are missing or unknown."
                          >{{ displayQuantity(total.recordedTotal) }}*</span
                        >
                      } @else {
                        {{ displayQuantity(total.recordedTotal) }}
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <nav class="pagination" aria-label="Recorded totals pagination">
            <span class="muted">{{ totalsTotalCount() }} matching items</span>
            <div class="page-controls">
              <button
                type="button"
                [disabled]="totalsLoading() || totalsPage() === 0"
                (click)="previousTotalsPage()"
              >
                Previous
              </button>
              <span aria-live="polite">
                Page {{ totalsPage() + 1 }} of {{ totalsPageCount() }}
              </span>
              <button
                type="button"
                [disabled]="totalsLoading() || totalsPage() + 1 >= totalsPageCount()"
                (click)="nextTotalsPage()"
              >
                Next
              </button>
            </div>
          </nav>
        }
      </section>
    }
  `,
  styles: [
    `
      :host {
        display: block;
        min-width: 0;
      }
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 10px 12px;
        margin: 8px 0;
        min-width: 0;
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
      h2 {
        margin: 0 0 8px;
      }
      .inventory-status {
        color: var(--muted);
      }
      .save-status {
        width: 180px;
        color: var(--muted);
        font-size: 12px;
        text-align: right;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      .holdings-toolbar {
        display: flex;
        align-items: end;
        flex-wrap: wrap;
        gap: 8px;
        margin: 0 0 6px;
      }
      .add-controls {
        display: grid;
        grid-template-columns: minmax(0, 1fr) auto;
        align-items: end;
        gap: 8px;
        width: min(360px, 100%);
      }
      .autocomplete {
        position: relative;
        min-width: 0;
      }
      .autocomplete label,
      .holdings-filter label,
      .totals-filter label {
        display: block;
        margin-bottom: 3px;
        font-size: 12px;
      }
      .autocomplete input,
      .holdings-filter input,
      .totals-filter input {
        width: 100%;
        margin: 0;
      }
      .holdings-filter,
      .totals-filter {
        width: min(220px, 100%);
      }
      .totals-filter {
        margin: 0 0 6px;
      }
      .suggestions {
        position: absolute;
        z-index: 5;
        top: calc(100% + 4px);
        right: 0;
        left: 0;
        max-height: 240px;
        overflow: auto;
        border: 1px solid var(--border);
        border-radius: 4px;
        background: var(--surface);
        box-shadow: 0 4px 12px rgb(0 0 0 / 18%);
      }
      .suggestions p {
        margin: 0;
        padding: 8px;
      }
      .suggestions button {
        display: flex;
        justify-content: space-between;
        gap: 12px;
        width: 100%;
        padding: 7px 9px;
        border: 0;
        border-bottom: 1px solid var(--border);
        background: transparent;
        color: inherit;
        text-align: left;
      }
      .suggestions button.active,
      .suggestions button:not(:disabled):hover {
        background: var(--control);
      }
      .suggestions button:disabled {
        opacity: 0.7;
      }
      input[type='number'] {
        width: 84px;
        height: 25px;
        margin: 0;
      }
      .quantity {
        color: var(--accent);
        background: transparent;
        border: 1px solid transparent;
        border-radius: 3px;
        min-width: 42px;
        min-height: 25px;
        padding: 1px 3px;
        text-align: left;
        cursor: pointer;
      }
      .quantity:hover {
        background: var(--control);
      }
      .inline-editor {
        display: flex;
        align-items: center;
        gap: 4px;
        min-height: 25px;
      }
      .inline-editor button {
        min-width: 48px;
        min-height: 25px;
        padding: 2px 6px;
      }
      .table-scroll {
        max-height: min(38vh, 340px);
        overflow: auto;
        overscroll-behavior: contain;
      }
      .totals-scroll {
        max-height: min(48vh, 420px);
      }
      table {
        width: 100%;
        border-collapse: separate;
        border-spacing: 0;
        text-align: left;
        font-size: 12px;
      }
      .holdings-table {
        table-layout: fixed;
        min-width: 700px;
      }
      .totals-table {
        table-layout: fixed;
      }
      .item-column {
        width: 320px;
      }
      .quantity-column {
        width: 180px;
      }
      .updated-column {
        width: 200px;
      }
      .remove-column {
        width: 68px;
      }
      .pending-removal th {
        color: var(--muted);
        text-decoration: line-through;
      }
      .removal-count,
      .remove-control {
        color: #cc8b85;
      }
      .removal-count {
        font-size: 12px;
      }
      .remove-control {
        width: 28px;
        height: 25px;
        padding: 4px;
        border: 0;
        background: transparent;
        cursor: pointer;
      }
      .remove-control:hover {
        background: var(--control);
      }
      .remove-control svg {
        width: 16px;
        height: 16px;
        fill: none;
        stroke: currentColor;
        stroke-width: 1.5;
        stroke-linecap: round;
        stroke-linejoin: round;
      }
      .undo-control {
        color: var(--muted);
      }
      .character-column {
        width: 112px;
      }
      .total-column {
        width: 100px;
      }
      th,
      td {
        height: 31px;
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
      }
      tbody th {
        font-weight: normal;
      }
      thead th {
        position: sticky;
        z-index: 2;
        top: 0;
        background: var(--surface);
      }
      tbody tr:hover,
      tbody tr:focus-within {
        background: var(--control);
      }
      .totals-table th,
      .totals-table td {
        white-space: nowrap;
      }
      .character-name {
        display: block;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      .totals-table th:first-child,
      .totals-table td:last-child,
      .totals-table thead th:last-child {
        position: sticky;
        background: var(--surface);
        z-index: 1;
      }
      .totals-table th:first-child {
        left: 0;
        overflow: hidden;
        text-overflow: ellipsis;
      }
      .totals-table td:last-child,
      .totals-table thead th:last-child {
        right: 0;
      }
      .totals-table thead th:first-child,
      .totals-table thead th:last-child {
        z-index: 3;
      }
      .totals-table tbody tr:hover th:first-child,
      .totals-table tbody tr:hover td:last-child,
      .totals-table tbody tr:focus-within th:first-child,
      .totals-table tbody tr:focus-within td:last-child {
        background: var(--control);
      }
      .holdings-table th:first-child {
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      .pagination {
        display: flex;
        justify-content: space-between;
        align-items: center;
        gap: 8px;
        margin-top: 6px;
        font-size: 12px;
      }
      .page-controls {
        display: flex;
        align-items: center;
        gap: 6px;
      }
      .pagination button {
        min-width: 28px;
        padding: 2px 6px;
      }
      button:focus-visible,
      input:focus-visible {
        outline: 2px solid var(--accent);
        outline-offset: 2px;
      }
      .muted {
        color: var(--muted);
      }
      .stale {
        color: #8a5a00;
      }
      .stale-icon {
        width: 12px;
        height: 12px;
        margin-right: 3px;
        vertical-align: -2px;
        fill: none;
        stroke: currentColor;
        stroke-width: 1.5;
        stroke-linecap: round;
        stroke-linejoin: round;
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
      .notice {
        padding: 8px;
        border-left: 3px solid var(--accent);
        background: var(--control);
      }
      .notice.error {
        border-color: #df8d8d;
      }
      @media (max-width: 700px) {
        .holdings-scroll {
          max-height: 42vh;
        }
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
  private readonly destroyRef = inject(DestroyRef);
  private readonly document = inject(DOCUMENT);
  private readonly api = inject(ApiService);
  private readonly drafts = inject(InventoryDrafts);
  readonly inventory = signal<InventoryEntry[]>([]);
  readonly totals = signal<InventoryTotal[]>([]);
  readonly totalsTotalCount = signal(0);
  readonly totalsLoading = signal(false);
  readonly inventoryLoading = signal(false);
  readonly bulkEditing = signal(false);
  readonly editingItemId = signal<number | null>(null);
  readonly catalogSearchTerm = signal('');
  readonly catalogSuggestions = signal<CatalogItem[]>([]);
  readonly catalogSearchLoading = signal(false);
  readonly catalogSearchCompleted = signal(false);
  readonly catalogSearchError = signal(false);
  readonly catalogSearchDismissed = signal(false);
  readonly activeSuggestionIndex = signal(-1);
  readonly holdingsFilter = signal('');
  readonly totalsFilter = signal('');
  readonly holdingsPage = signal(0);
  readonly totalsPage = signal(0);
  readonly inventoryError = signal('');
  readonly totalsError = signal('');
  readonly saveError = signal('');
  readonly saveMessage = signal('');
  selectedItem: InventoryItemRow | null = null;
  itemToAdd: CatalogItem | null = null;
  quantity: number | null = null;
  private readonly catalogSearchRequests = new Subject<CatalogSearchRequest>();
  private readonly totalsFilterChanges = new Subject<void>();
  private inlineEditOriginal: {
    characterId: string;
    itemId: number;
    quantity: number | null;
    draft: InventoryDraft | null;
  } | null = null;
  private catalogSearchRequest = 0;
  private characterRequest = 0;
  private totalsRequest = 0;
  private visibleCharacterId: string | null = null;
  private pendingFocusItemId: number | null = null;

  constructor() {
    this.totalsFilterChanges
      .pipe(debounceTime(250), takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.loadTotals());
    this.catalogSearchRequests
      .pipe(
        switchMap(({ query, request }) => {
          if (query.length < 3) {
            return of<CatalogSearchResult>({ request, items: [], error: false });
          }
          return timer(250).pipe(
            switchMap(() =>
              this.api.items(query, CATALOG_SUGGESTION_LIMIT, 0).pipe(
                map((items): CatalogSearchResult => ({ request, items, error: false })),
                catchError(() => of<CatalogSearchResult>({ request, items: [], error: true })),
              ),
            ),
            finalize(() => {
              if (request === this.catalogSearchRequest) this.catalogSearchLoading.set(false);
            }),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        if (result.request !== this.catalogSearchRequest) return;
        this.catalogSuggestions.set(result.items);
        this.catalogSearchError.set(result.error);
        this.catalogSearchCompleted.set(true);
        this.catalogSearchLoading.set(false);
        this.activeSuggestionIndex.set(-1);
      });

    effect(() => {
      const characterId = this.context.characterId();
      this.drafts.savedVersionFor(characterId);
      this.loadCharacterInventory(characterId);
    });
    effect(() => {
      this.drafts.inventoryTotalsVersion();
      this.context.characters();
      untracked(() => this.loadTotals());
    });
  }

  onCatalogSearchInput(event: Event): void {
    const target = event.currentTarget;
    if (!(target instanceof HTMLInputElement)) return;
    const query = target.value.trim();
    const request = ++this.catalogSearchRequest;
    this.catalogSearchTerm.set(target.value);
    this.itemToAdd = null;
    this.catalogSearchDismissed.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchError.set(false);
    this.catalogSuggestions.set([]);
    this.activeSuggestionIndex.set(-1);
    this.catalogSearchLoading.set(query.length >= 3);
    this.catalogSearchRequests.next({ query, request });
  }

  retryCatalogSearch(): void {
    const query = this.catalogSearchTerm().trim();
    if (query.length < 3) return;
    const request = ++this.catalogSearchRequest;
    this.catalogSearchError.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchLoading.set(true);
    this.catalogSearchRequests.next({ query, request });
  }

  showCatalogSearchPanel(): boolean {
    return (
      this.catalogSearchTerm().trim().length >= 3 &&
      !this.catalogSearchDismissed() &&
      (this.catalogSearchLoading() || this.catalogSearchError() || this.catalogSearchCompleted())
    );
  }

  catalogSuggestionId(index: number): string {
    return `inventory-catalog-option-${index}`;
  }

  activeSuggestionId(): string | null {
    const index = this.activeSuggestionIndex();
    return index >= 0 ? this.catalogSuggestionId(index) : null;
  }

  setActiveSuggestion(index: number): void {
    const item = this.catalogSuggestions()[index];
    if (item && !this.isItemRecorded(item.id)) this.activeSuggestionIndex.set(index);
  }

  onCatalogSearchKeydown(event: KeyboardEvent): void {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      if (!this.showCatalogSearchPanel()) return;
      event.preventDefault();
      this.moveActiveSuggestion(event.key === 'ArrowDown' ? 1 : -1);
      return;
    }
    if (event.key === 'Enter' && this.showCatalogSearchPanel()) {
      const item = this.catalogSuggestions()[this.activeSuggestionIndex()];
      if (!item || this.isItemRecorded(item.id)) return;
      event.preventDefault();
      this.selectCatalogItem(item);
      return;
    }
    if (event.key === 'Escape' && this.showCatalogSearchPanel()) {
      event.preventDefault();
      this.catalogSearchDismissed.set(true);
      this.activeSuggestionIndex.set(-1);
    }
  }

  selectCatalogItem(item: CatalogItem): void {
    if (this.isItemRecorded(item.id)) return;
    this.itemToAdd = item;
    this.catalogSearchTerm.set(item.name);
    this.catalogSearchDismissed.set(true);
    this.activeSuggestionIndex.set(-1);
  }

  setHoldingsFilter(value: string): void {
    this.holdingsFilter.set(value);
    this.holdingsPage.set(0);
  }

  previousHoldingsPage(): void {
    this.holdingsPage.update((page) => Math.max(0, page - 1));
  }

  nextHoldingsPage(): void {
    this.holdingsPage.update((page) => Math.min(this.holdingsPageCount() - 1, page + 1));
  }

  holdingsPageCount(): number {
    return Math.max(1, Math.ceil(this.filteredHoldings().length / HOLDINGS_PAGE_SIZE));
  }

  setTotalsFilter(value: string): void {
    this.totalsFilter.set(value);
    this.totalsPage.set(0);
    this.totalsRequest++;
    this.totals.set([]);
    this.totalsTotalCount.set(0);
    this.totalsError.set('');
    this.totalsLoading.set(true);
    this.totalsFilterChanges.next();
  }

  previousTotalsPage(): void {
    if (this.totalsPage() === 0 || this.totalsLoading()) return;
    this.totalsPage.update((page) => page - 1);
    this.loadTotals();
  }

  nextTotalsPage(): void {
    if (this.totalsPage() + 1 >= this.totalsPageCount() || this.totalsLoading()) return;
    this.totalsPage.update((page) => page + 1);
    this.loadTotals();
  }

  totalsPageCount(): number {
    return Math.max(1, Math.ceil(this.totalsTotalCount() / TOTALS_PAGE_SIZE));
  }

  loadTotals(): void {
    const request = ++this.totalsRequest;
    this.totalsError.set('');
    this.totalsLoading.set(true);
    this.api
      .inventoryTotals(TOTALS_PAGE_SIZE, this.totalsPage() * TOTALS_PAGE_SIZE, this.totalsFilter())
      .subscribe({
        next: (page) => {
          if (request !== this.totalsRequest) return;
          const pageCount = Math.max(1, Math.ceil(page.totalCount / TOTALS_PAGE_SIZE));
          if (this.totalsPage() >= pageCount) {
            this.totalsPage.set(pageCount - 1);
            this.loadTotals();
            return;
          }
          this.totals.set(page.items);
          this.totalsTotalCount.set(page.totalCount);
          this.totalsLoading.set(false);
        },
        error: () => {
          if (request !== this.totalsRequest) return;
          this.totalsError.set('Inventory totals could not be loaded.');
          this.totalsLoading.set(false);
        },
      });
  }

  reloadInventory(): void {
    this.loadCharacterInventory(this.context.characterId());
  }

  selectItem(item: InventoryItemRow | null): void {
    this.selectedItem = item;
    this.syncSelectedQuantity();
  }

  startEditing(item: InventoryItemRow): void {
    const characterId = this.context.characterId();
    this.inlineEditOriginal = characterId
      ? {
          characterId,
          itemId: item.id,
          quantity: this.quantityFor(item.id),
          draft: this.drafts.get(characterId, item.id),
        }
      : null;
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

  toggleRemoval(itemId: number): void {
    const characterId = this.context.characterId();
    if (!characterId || this.hasPendingSave()) return;
    if (this.isPendingRemoval(itemId)) {
      this.drafts.undoRemoval(characterId, itemId);
    } else {
      this.drafts.markRemoval(characterId, itemId, this.quantityFor(itemId));
    }
    this.saveError.set('');
    this.saveMessage.set('');
  }

  isPendingRemoval(itemId: number): boolean {
    const characterId = this.context.characterId();
    return !!characterId && this.drafts.get(characterId, itemId)?.removal === true;
  }

  pendingRemovalCount(): number {
    const characterId = this.context.characterId();
    return characterId
      ? this.drafts.forCharacter(characterId).filter((draft) => draft.removal).length
      : 0;
  }

  addItem(): void {
    const characterId = this.context.characterId();
    if (!characterId || !this.itemToAdd || this.inventoryError()) return;
    if (this.isItemRecorded(this.itemToAdd.id)) return;
    const item = this.itemToAdd;
    this.drafts.set(characterId, item.id, null, item.name);
    this.selectItem(item);
    this.bulkEditing.set(true);
    this.saveMessage.set('');
    this.clearCatalogSearch();
  }

  save(): void {
    const characterId = this.context.characterId();
    const item = this.selectedItem;
    const quantity = this.quantity;
    if (!characterId || !item || this.inventoryLoading() || this.inventoryError()) return;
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
            if (!this.drafts.get(characterId, item.id)) {
              if (this.editingItemId() === item.id) this.pendingFocusItemId = item.id;
              this.editingItemId.set(null);
              this.inlineEditOriginal = null;
            }
          }
        },
        error: () => {
          if (this.context.characterId() === characterId && this.selectedItem?.id === item.id) {
            this.saveError.set(`Could not save ${item.name}.`);
          }
        },
      });
  }

  saveBulk(): void {
    const characterId = this.context.characterId();
    if (!characterId || this.inventoryLoading() || this.inventoryError()) return;
    const submittedDrafts = this.drafts.forCharacter(characterId);
    if (submittedDrafts.length === 0) return;
    if (
      submittedDrafts.some((update) => !update.removal && !this.isValidQuantity(update.quantity))
    ) {
      this.saveError.set('Enter nonnegative whole quantities or leave them blank for unknown.');
      return;
    }
    if (!this.drafts.beginBulkSave(characterId)) return;

    this.saveError.set('');
    this.saveMessage.set('');
    const updates = submittedDrafts
      .filter((draft) => !draft.removal || this.inventoryEntry(draft.itemId) !== undefined)
      .map((draft) =>
        draft.removal
          ? { itemId: draft.itemId, remove: true as const }
          : { itemId: draft.itemId, quantity: draft.quantity },
      );
    const request = updates.length
      ? this.api.setInventoryBulk(characterId, updates)
      : of({ updated: 0 });
    request.pipe(finalize(() => this.drafts.endBulkSave(characterId))).subscribe({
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
    const pendingDrafts = this.drafts.forCharacter(characterId);
    if (pendingDrafts.length === 0) {
      this.bulkEditing.set(false);
      this.editingItemId.set(null);
      return;
    }
    if (!confirm('Discard unsaved inventory edits for this character?')) return;
    if (!this.drafts.clear(characterId)) return;
    this.bulkEditing.set(false);
    this.editingItemId.set(null);
    this.inlineEditOriginal = null;
    this.saveError.set('');
    this.saveMessage.set('');
    this.holdingsPage.update((page) => Math.min(page, this.holdingsPageCount() - 1));
    this.syncSelectedQuantity();
  }

  filteredHoldings(): InventoryItemRow[] {
    const characterId = this.context.characterId();
    if (!characterId) return [];
    const itemsById = new Map<number, InventoryItemRow>();
    for (const entry of this.inventory()) {
      itemsById.set(entry.itemId, { id: entry.itemId, name: entry.name });
    }
    for (const draft of this.drafts.forCharacter(characterId)) {
      if (itemsById.has(draft.itemId)) continue;
      if (draft.itemName) {
        itemsById.set(draft.itemId, { id: draft.itemId, name: draft.itemName });
      }
    }
    const filter = this.holdingsFilter().trim().toLocaleLowerCase();
    return Array.from(itemsById.values())
      .filter((item) => item.name.toLocaleLowerCase().includes(filter))
      .sort((left, right) => left.name.localeCompare(right.name));
  }

  visibleItems(): InventoryItemRow[] {
    const items = this.filteredHoldings();
    const start = this.holdingsPage() * HOLDINGS_PAGE_SIZE;
    return items.slice(start, start + HOLDINGS_PAGE_SIZE);
  }

  isItemRecorded(itemId: number): boolean {
    return this.inventoryEntry(itemId) !== undefined || this.hasDraft(itemId);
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

  hasSavedInventoryRecord(itemId: number): boolean {
    return this.inventoryEntry(itemId) !== undefined;
  }

  recordFreshness(updatedAt: string | null | undefined) {
    return freshnessStatus(updatedAt, this.context.inventoryFreshnessInterval());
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
    return formatCount(quantity);
  }

  holdingFor(
    total: { holdings: Array<{ characterId: string; quantity: number | null }> },
    characterId: string,
  ): number | null {
    return total.holdings.find((holding) => holding.characterId === characterId)?.quantity ?? null;
  }

  isValidQuantity(quantity: number | null): boolean {
    return quantity == null || (Number.isInteger(quantity) && quantity >= 0);
  }

  onInlineQuantityKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      event.preventDefault();
      this.save();
    } else if (event.key === 'Escape') {
      event.preventDefault();
      this.cancelInlineEdit();
    }
  }

  cancelInlineEdit(): void {
    const itemId = this.editingItemId();
    if (itemId === null || this.hasPendingSave()) return;
    const characterId = this.context.characterId();
    const original = this.inlineEditOriginal;
    if (characterId && original?.characterId === characterId && original.itemId === itemId) {
      if (original.draft) {
        this.drafts.set(characterId, itemId, original.draft.quantity, original.draft.itemName);
      } else {
        const draft = this.drafts.get(characterId, itemId);
        if (draft) this.drafts.removeIfUnchanged(characterId, itemId, draft.revision);
      }
      this.quantity = original.quantity;
    } else {
      this.syncSelectedQuantity();
    }
    this.editingItemId.set(null);
    this.inlineEditOriginal = null;
    this.focusQuantityButton(itemId);
  }

  private moveActiveSuggestion(direction: 1 | -1): void {
    const selectable = this.catalogSuggestions()
      .map((item, index) => ({ item, index }))
      .filter(({ item }) => !this.isItemRecorded(item.id))
      .map(({ index }) => index);
    if (selectable.length === 0) return;
    const current = selectable.indexOf(this.activeSuggestionIndex());
    const next =
      current === -1
        ? direction === 1
          ? 0
          : selectable.length - 1
        : (current + direction + selectable.length) % selectable.length;
    this.activeSuggestionIndex.set(selectable[next]);
  }

  private clearCatalogSearch(): void {
    const request = ++this.catalogSearchRequest;
    this.catalogSearchRequests.next({ query: '', request });
    this.catalogSearchTerm.set('');
    this.itemToAdd = null;
    this.catalogSuggestions.set([]);
    this.catalogSearchLoading.set(false);
    this.catalogSearchCompleted.set(false);
    this.catalogSearchError.set(false);
    this.catalogSearchDismissed.set(true);
    this.activeSuggestionIndex.set(-1);
  }

  private focusQuantityButton(itemId: number): void {
    afterNextRender(
      () => {
        this.quantityButtons
          .find((button) => button.nativeElement.dataset['itemId'] === String(itemId))
          ?.nativeElement.focus();
      },
      { injector: this.injector },
    );
  }

  private readonly characters = signal<Character[]>([]);

  private loadCharacterInventory(characterId: string | null): void {
    const request = ++this.characterRequest;
    const characterChanged = this.visibleCharacterId !== characterId;
    this.visibleCharacterId = characterId;
    if (characterChanged) {
      this.inventory.set([]);
      this.quantity = null;
    }
    this.inventoryError.set('');
    this.inventoryLoading.set(false);
    if (characterChanged) {
      this.bulkEditing.set(false);
      this.editingItemId.set(null);
      this.pendingFocusItemId = null;
      this.inlineEditOriginal = null;
      this.saveError.set('');
      this.saveMessage.set('');
      this.holdingsPage.set(0);
      this.clearCatalogSearch();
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
        if (this.selectedItem === null && character.inventory?.[0]) {
          this.selectedItem = {
            id: character.inventory[0].itemId,
            name: character.inventory[0].name,
          };
        }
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
