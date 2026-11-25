import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService, Character, CatalogItem } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-inventory-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">Select a character for inventory editing.</section>
    } @else {
      <section class="panel">
        <label
          >Item
          <select [(ngModel)]="selectedItem">
            @for (item of items(); track item.id) {
              <option [ngValue]="item">{{ item.name }}</option>
            }
          </select>
        </label>
        <label
          >Quantity (blank means unknown)
          <input type="number" [(ngModel)]="quantity" min="0" placeholder="Unknown" />
        </label>
        <button (click)="save()">Save quantity</button>
        <button (click)="saveAndClear()">Set unknown</button>
      </section>
      <section class="panel">
        <h2>Recorded totals across characters</h2>
        @for (total of totals(); track total.itemId) {
          <div>
            {{ total.name }} ·
            {{ total.recordedTotal == null ? 'Unknown' : total.recordedTotal }}
            ({{ total.characterCount }} characters{{ total.hasUnknown ? ', some unknown' : '' }})
          </div>
        }
        @if (totals().length === 0) {
          <p class="muted">No recorded inventory totals.</p>
        }
      </section>
      <section class="panel">
        <h2>Bulk quantity update</h2>
        @for (item of items(); track item.id) {
          <label>
            <input
              type="checkbox"
              [checked]="bulkSelected.has(item.id)"
              (change)="toggleBulk(item.id)"
            />
            {{ item.name }}
          </label>
        }
        <label
          >New quantity (blank means unknown)
          <input type="number" [(ngModel)]="bulkQuantity" min="0" placeholder="Unknown" />
        </label>
        <button (click)="saveBulk()">Save selected</button>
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
      label {
        display: block;
        margin: 8px 0;
      }
    `,
  ],
})
export class InventoryPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'inventory')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  readonly items = signal<CatalogItem[]>([]);
  readonly totals = signal<
    Array<{
      itemId: number;
      name: string;
      characterCount: number;
      recordedTotal: number | null;
      hasUnknown: boolean;
    }>
  >([]);
  selectedItem: CatalogItem | null = null;
  quantity: number | null = null;
  readonly bulkSelected = new Set<number>();
  bulkQuantity: number | null = null;

  constructor() {
    this.api.items().subscribe({
      next: (value) => {
        this.items.set(value);
        this.selectedItem = value[0] ?? null;
      },
      error: () => this.items.set([]),
    });
    this.loadTotals();
  }

  loadTotals() {
    this.api.inventoryTotals().subscribe({
      next: (value) => this.totals.set(value),
      error: () => this.totals.set([]),
    });
  }

  save() {
    const characterId = this.context.characterId();
    if (!characterId || !this.selectedItem) return;
    this.api
      .setInventory(characterId, this.selectedItem.id, this.quantity)
      .subscribe(() => this.loadTotals());
  }

  saveAndClear() {
    this.quantity = null;
    this.save();
  }

  toggleBulk(itemId: number) {
    if (this.bulkSelected.has(itemId)) this.bulkSelected.delete(itemId);
    else this.bulkSelected.add(itemId);
  }

  saveBulk() {
    const characterId = this.context.characterId();
    if (!characterId || this.bulkSelected.size === 0) return;
    const updates = Array.from(this.bulkSelected).map((itemId) => ({
      itemId,
      quantity: this.bulkQuantity,
    }));
    this.api.setInventoryBulk(characterId, updates).subscribe(() => this.loadTotals());
  }
}
