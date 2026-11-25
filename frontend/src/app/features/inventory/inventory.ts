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
  selectedItem: CatalogItem | null = null;
  quantity: number | null = null;

  constructor() {
    this.api.items().subscribe({
      next: (value) => {
        this.items.set(value);
        this.selectedItem = value[0] ?? null;
      },
      error: () => this.items.set([]),
    });
  }

  save() {
    const characterId = this.context.characterId();
    if (!characterId || !this.selectedItem) return;
    this.api.setInventory(characterId, this.selectedItem.id, this.quantity).subscribe();
  }
}
