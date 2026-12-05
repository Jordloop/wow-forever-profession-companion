import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService, CatalogItem, Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { InventoryPage } from './inventory';

const catalog: CatalogItem[] = [
  {
    id: 2770,
    name: 'Copper Ore',
    vendorSellCopper: null,
    retrievedAt: null,
    verificationStatus: 'UNVERIFIED',
  },
  {
    id: 2840,
    name: 'Copper Bar',
    vendorSellCopper: null,
    retrievedAt: null,
    verificationStatus: 'UNVERIFIED',
  },
];

const firstCharacter: Character = {
  id: 'character-one',
  name: 'Character One',
  inventory: [
    { itemId: 2770, name: 'Copper Ore', quantity: 12, updatedAt: '2026-11-25T10:00:00Z' },
    { itemId: 2840, name: 'Copper Bar', quantity: 0, updatedAt: '2026-11-25T10:00:00Z' },
  ],
};

const secondCharacter: Character = {
  id: 'character-two',
  name: 'Character Two',
  inventory: [{ itemId: 2770, name: 'Copper Ore', quantity: 0, updatedAt: '2026-11-25T10:01:00Z' }],
};

describe('InventoryPage', () => {
  let context: ApplicationContext;
  let fixture: ComponentFixture<InventoryPage>;
  let api: {
    items: ReturnType<typeof vi.fn>;
    character: ReturnType<typeof vi.fn>;
    inventoryTotals: ReturnType<typeof vi.fn>;
    setInventory: ReturnType<typeof vi.fn>;
    setInventoryBulk: ReturnType<typeof vi.fn>;
  };

  beforeEach(async () => {
    api = {
      items: vi.fn(() => of(catalog)),
      character: vi.fn((id: string) =>
        of(id === firstCharacter.id ? firstCharacter : secondCharacter),
      ),
      inventoryTotals: vi.fn(() => of({ items: [], totalCount: 0 })),
      setInventory: vi.fn(() => of({})),
      setInventoryBulk: vi.fn(() => of({ updated: 0 })),
    };
    await TestBed.configureTestingModule({
      imports: [InventoryPage],
      providers: [ApplicationContext, { provide: ApiService, useValue: api }],
    }).compileComponents();
    context = TestBed.inject(ApplicationContext);
  });

  afterEach(() => localStorage.clear());

  it('debounces trimmed catalog searches and never requests fewer than three characters', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    vi.useFakeTimers();
    try {
      const input = fixture.nativeElement.querySelector('#catalog-item-search') as HTMLInputElement;
      input.value = '  or ';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      await vi.advanceTimersByTimeAsync(300);
      expect(api.items).not.toHaveBeenCalled();
      expect(page.showCatalogSearchPanel()).toBe(false);

      input.value = '  ore ';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      await vi.advanceTimersByTimeAsync(249);
      expect(api.items).not.toHaveBeenCalled();
      await vi.advanceTimersByTimeAsync(1);
      fixture.detectChanges();

      expect(api.items).toHaveBeenCalledWith('ore', 10, 0);
      expect(page.catalogSuggestions()).toEqual(catalog);
      expect(page.showCatalogSearchPanel()).toBe(true);
    } finally {
      vi.useRealTimers();
    }
  });

  it('ignores stale catalog responses and prevents adding an already recorded draft twice', async () => {
    const firstSearch = new Subject<CatalogItem[]>();
    const secondSearch = new Subject<CatalogItem[]>();
    api.items.mockImplementation((query: string) => (query === 'ore' ? firstSearch : secondSearch));
    api.character.mockReturnValue(of({ ...firstCharacter, inventory: [] }));
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    vi.useFakeTimers();
    try {
      const input = fixture.nativeElement.querySelector('#catalog-item-search') as HTMLInputElement;
      input.value = 'ore';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      await vi.advanceTimersByTimeAsync(250);
      input.value = 'copper';
      input.dispatchEvent(new Event('input', { bubbles: true }));
      await vi.advanceTimersByTimeAsync(250);
      secondSearch.next([catalog[1]]);
      firstSearch.next([catalog[0]]);
      expect(page.catalogSuggestions()).toEqual([catalog[1]]);
    } finally {
      vi.useRealTimers();
    }

    page.selectCatalogItem(catalog[1]);
    page.addItem();
    expect(page.draftCount()).toBe(1);
    page.selectCatalogItem(catalog[1]);
    page.addItem();
    expect(page.draftCount()).toBe(1);
    expect(page.visibleItems().map((item) => item.name)).toContain('Copper Bar');
  });

  it('paginates active holdings locally and preserves unknown versus known zero formatting', async () => {
    context.selectCharacter(firstCharacter.id);
    const inventory = Array.from({ length: 27 }, (_, index) => ({
      itemId: 3000 + index,
      name: `Item ${String(index).padStart(2, '0')}`,
      quantity: index === 0 ? 0 : null,
      updatedAt: '2026-11-25T10:00:00Z',
    }));
    api.character.mockReturnValue(of({ ...firstCharacter, inventory }));
    const page = await mount();

    expect(page.visibleItems()).toHaveLength(25);
    expect(page.holdingsPageCount()).toBe(2);
    expect(page.displayQuantity(0)).toBe('0');
    expect(page.displayQuantity(null)).toBe('--');

    page.nextHoldingsPage();
    expect(page.visibleItems()).toHaveLength(2);
    page.setHoldingsFilter('item 26');
    expect(page.holdingsPage()).toBe(0);
    expect(page.visibleItems().map((item) => item.name)).toEqual(['Item 26']);
  });

  it('loads the selected character quantity and reloads the value for another item', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();

    expect(page.selectedItem?.id).toBe(2770);
    expect(page.quantity).toBe(12);

    page.selectItem(catalog[1]);
    expect(page.quantity).toBe(0);
    expect(page.lastUpdated(2840)).toBe('2026-11-25T10:00:00Z');
  });

  it('ignores a slower character response and never carries its quantity into another character', async () => {
    const firstResponse = new Subject<Character>();
    const secondResponse = new Subject<Character>();
    api.character.mockImplementation((id: string) =>
      id === firstCharacter.id ? firstResponse : secondResponse,
    );
    context.selectCharacter(firstCharacter.id);
    const page = await mount();

    context.selectCharacter(secondCharacter.id);
    fixture.detectChanges();
    secondResponse.next(secondCharacter);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.quantity).toBe(0);

    firstResponse.next({
      ...firstCharacter,
      inventory: [
        { itemId: 2770, name: 'Copper Ore', quantity: 99, updatedAt: '2026-11-25T09:00:00Z' },
      ],
    });
    await fixture.whenStable();
    fixture.detectChanges();

    expect(context.characterId()).toBe(secondCharacter.id);
    expect(page.quantity).toBe(0);
  });

  it('marks stale records individually without changing quantities across character switches', async () => {
    const now = Date.now();
    const staleInventory: NonNullable<Character['inventory']> = [
      {
        itemId: 2770,
        name: 'Copper Ore',
        quantity: 12,
        updatedAt: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString(),
      },
      { itemId: 2840, name: 'Copper Bar', quantity: 0, updatedAt: null },
    ];
    const staleCharacter: Character = {
      ...firstCharacter,
      inventory: staleInventory,
    };
    const freshCharacter: Character = {
      ...secondCharacter,
      inventory: [
        {
          itemId: 2770,
          name: 'Copper Ore',
          quantity: 0,
          updatedAt: new Date(now - 60 * 60 * 1000).toISOString(),
        },
      ],
    };
    api.character.mockImplementation((id: string) =>
      of(id === staleCharacter.id ? staleCharacter : freshCharacter),
    );
    context.selectCharacter(staleCharacter.id);
    const page = await mount();
    fixture.detectChanges();

    expect(page.recordFreshness(staleInventory[0].updatedAt)).toBe('stale');
    expect(page.recordFreshness(staleInventory[1].updatedAt)).toBe('unknown');
    expect(page.quantityFor(2770)).toBe(12);
    expect(page.quantityFor(2840)).toBe(0);
    expect(page.hasSavedInventoryRecord(2840)).toBe(true);
    expect(fixture.nativeElement.querySelectorAll('time.stale')).toHaveLength(1);
    expect(fixture.nativeElement.querySelector('time.stale').textContent).toContain(
      'Quantity remains usable in calculations.',
    );
    expect(fixture.nativeElement.textContent).toContain('Update time unknown');

    context.selectCharacter(freshCharacter.id);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(page.recordFreshness(page.lastUpdated(2770))).toBe('fresh');
    expect(page.quantityFor(2770)).toBe(0);
    expect(fixture.nativeElement.querySelectorAll('time.stale')).toHaveLength(0);
  });

  it('keeps unsaved quantities with their original character while switching', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.editSelectedQuantity(99);

    context.selectCharacter(secondCharacter.id);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.quantity).toBe(0);

    context.selectCharacter(firstCharacter.id);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.quantity).toBe(99);
  });

  it('keeps a newly opened bulk editor open while a save refreshes the same character', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    const refresh = new Subject<Character>();
    const newItem = { ...catalog[1], id: 990000105, name: 'Tin Ore' };
    api.character.mockReturnValueOnce(refresh);

    page.editItem(2770, 20);
    page.saveBulk();
    page.itemToAdd = newItem;
    page.addItem();
    fixture.detectChanges();

    expect(page.bulkEditing()).toBe(true);
    expect(page.inventory()).toHaveLength(2);
    refresh.next(firstCharacter);
    refresh.complete();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.bulkEditing()).toBe(true);
  });

  it('retains failed single-item edits and clears them after a successful retry', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.editSelectedQuantity(20);
    api.setInventory
      .mockReturnValueOnce(throwError(() => new Error('synthetic save failure')))
      .mockReturnValueOnce(of({ itemId: 2770, quantity: 20 }));

    page.save();
    expect(page.saveError()).toBe('Could not save Copper Ore.');
    expect(page.draftCount()).toBe(1);
    expect(context.hasUnsavedEdits()).toBe(true);

    page.save();
    expect(page.saveError()).toBe('');
    expect(page.saveMessage()).toBe('Copper Ore quantity saved.');
    expect(page.draftCount()).toBe(0);
    expect(context.hasUnsavedEdits()).toBe(false);
    expect(api.setInventory).toHaveBeenLastCalledWith(firstCharacter.id, 2770, 20);
  });

  it('preserves a newer single-item draft when a delayed save completes after navigation', async () => {
    context.selectCharacter(firstCharacter.id);
    const pendingSave = new Subject<object>();
    api.setInventory.mockReturnValueOnce(pendingSave);
    const originalPage = await mount();

    originalPage.editSelectedQuantity(20);
    originalPage.save();
    expect(originalPage.isSingleSaving()).toBe(true);

    fixture.destroy();
    const reopenedPage = await mount();
    reopenedPage.editSelectedQuantity(30);
    expect(reopenedPage.quantity).toBe(30);
    expect(context.hasUnsavedEdits()).toBe(true);

    pendingSave.next({});
    pendingSave.complete();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(reopenedPage.quantity).toBe(30);
    expect(reopenedPage.draftCount()).toBe(1);
    expect(reopenedPage.hasDraft(2770)).toBe(true);
    expect(reopenedPage.isSingleSaving()).toBe(false);
    expect(context.hasUnsavedEdits()).toBe(true);

    reopenedPage.save();
    expect(reopenedPage.draftCount()).toBe(0);
    expect(context.hasUnsavedEdits()).toBe(false);
    expect(api.setInventory).toHaveBeenNthCalledWith(1, firstCharacter.id, 2770, 20);
    expect(api.setInventory).toHaveBeenNthCalledWith(2, firstCharacter.id, 2770, 30);
  });

  it('cancels inline edits on Escape without losing a pre-existing draft', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();

    page.startEditing({ id: 2770, name: 'Copper Ore' });
    page.editSelectedQuantity(99);
    page.cancelInlineEdit();
    fixture.detectChanges();
    expect(page.quantityFor(2770)).toBe(12);
    expect(page.draftCount()).toBe(0);

    page.editItem(2770, 25);
    page.startEditing({ id: 2770, name: 'Copper Ore' });
    page.editSelectedQuantity(35);
    page.cancelInlineEdit();
    fixture.detectChanges();

    expect(page.quantityFor(2770)).toBe(25);
    expect(page.draftCount()).toBe(1);
    expect(context.hasUnsavedEdits()).toBe(true);
  });

  it('keeps newer bulk edits and unsaved protection after a delayed response', async () => {
    context.selectCharacter(firstCharacter.id);
    const pendingSave = new Subject<object>();
    api.setInventoryBulk.mockReturnValueOnce(pendingSave);
    const page = await mount();
    page.editItem(2770, 10);
    page.editItem(2840, 3);

    page.saveBulk();
    expect(page.isBulkSaving()).toBe(true);
    expect(page.hasPendingSave()).toBe(true);

    page.discardEdits();
    page.editSelectedQuantity(15);
    expect(context.hasUnsavedEdits()).toBe(true);

    pendingSave.next({ updated: 2 });
    pendingSave.complete();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(page.isBulkSaving()).toBe(false);
    expect(page.hasDraft(2770)).toBe(true);
    expect(page.quantityFor(2770)).toBe(15);
    expect(page.hasDraft(2840)).toBe(false);
    expect(page.draftCount()).toBe(1);
    expect(context.hasUnsavedEdits()).toBe(true);
    expect(api.setInventoryBulk).toHaveBeenCalledWith(firstCharacter.id, [
      { itemId: 2770, quantity: 10 },
      { itemId: 2840, quantity: 3 },
    ]);
  });

  it('submits all edited items together without converting unknown to zero', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.editItem(2770, 0);
    page.editItem(2840, null);

    page.saveBulk();

    expect(api.setInventoryBulk).toHaveBeenCalledWith(firstCharacter.id, [
      { itemId: 2770, quantity: 0 },
      { itemId: 2840, quantity: null },
    ]);
  });

  it('marks and undoes removal while preserving an earlier quantity draft', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.bulkEditing.set(true);
    page.editItem(2770, 17);
    fixture.detectChanges();
    const remove = fixture.nativeElement.querySelector(
      'button[aria-label="Remove Copper Ore"]',
    ) as HTMLButtonElement;
    remove.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.pendingRemovalCount()).toBe(1);
    expect(fixture.nativeElement.querySelector('.pending-removal')?.textContent).toContain(
      'Copper Ore',
    );
    expect(
      (
        fixture.nativeElement.querySelector(
          'input[aria-label="Copper Ore quantity"]',
        ) as HTMLInputElement
      ).disabled,
    ).toBe(true);
    (
      fixture.nativeElement.querySelector(
        'button[aria-label="Undo removal of Copper Ore"]',
      ) as HTMLButtonElement
    ).click();
    fixture.detectChanges();
    expect(page.pendingRemovalCount()).toBe(0);
    expect(page.quantityFor(2770)).toBe(17);
    expect(page.draftCount()).toBe(1);
  });

  it('saves edits and removals together, retaining both after failure', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    api.setInventoryBulk.mockReturnValueOnce(throwError(() => new Error('failed')));
    page.toggleRemoval(2770);
    page.editItem(2840, 0);
    page.saveBulk();
    expect(api.setInventoryBulk).toHaveBeenLastCalledWith(firstCharacter.id, [
      { itemId: 2770, remove: true },
      { itemId: 2840, quantity: 0 },
    ]);
    expect(page.saveError()).toBe('Could not save the inventory changes.');
    expect(page.pendingRemovalCount()).toBe(1);
    expect(page.draftCount()).toBe(2);
    page.saveBulk();
    expect(page.draftCount()).toBe(0);
  });

  it('keeps removals isolated across characters, filters and discard', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.toggleRemoval(2770);
    page.setHoldingsFilter('bar');
    expect(page.pendingRemovalCount()).toBe(1);
    context.selectCharacter(secondCharacter.id);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.pendingRemovalCount()).toBe(0);
    expect(page.quantityFor(2770)).toBe(0);
    context.selectCharacter(firstCharacter.id);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(page.isPendingRemoval(2770)).toBe(true);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    page.discardEdits();
    expect(page.pendingRemovalCount()).toBe(0);
    expect(page.quantityFor(2770)).toBe(12);
    expect(api.setInventoryBulk).not.toHaveBeenCalled();
    confirm.mockRestore();
  });

  it('discards a newly added row marked for removal without creating a record', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.itemToAdd = { ...catalog[0], id: 10001, name: 'New material' };
    page.addItem();
    page.toggleRemoval(10001);
    page.saveBulk();
    expect(api.setInventoryBulk).not.toHaveBeenCalled();
    expect(page.draftCount()).toBe(0);
  });

  it('retains pending removals across holdings pages', async () => {
    const inventory = Array.from({ length: 26 }, (_, index) => ({
      itemId: index + 1,
      name: `Material ${String(index + 1).padStart(2, '0')}`,
      quantity: index,
      updatedAt: '',
    }));
    api.character.mockReturnValue(of({ ...firstCharacter, inventory }));
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.bulkEditing.set(true);
    page.toggleRemoval(1);
    page.nextHoldingsPage();
    expect(page.visibleItems().map((item) => item.id)).toEqual([26]);
    page.toggleRemoval(26);
    page.previousHoldingsPage();
    expect(page.isPendingRemoval(1)).toBe(true);
    expect(page.pendingRemovalCount()).toBe(2);
  });

  it('shows partial totals with accessible context and preserves zero and missing holdings', async () => {
    context.setCharacters([
      { id: firstCharacter.id, name: firstCharacter.name },
      { id: secondCharacter.id, name: secondCharacter.name },
      { id: 'missing', name: 'Missing Character' },
    ]);
    context.selectCharacter(firstCharacter.id);
    api.inventoryTotals.mockReturnValue(
      of({
        items: [
          {
            itemId: 2770,
            name: 'Copper Ore',
            recordedTotal: 12,
            characterCount: 2,
            knownCharacterCount: 2,
            totalCharacterCount: 3,
            hasUnknown: true,
            holdings: [
              { characterId: firstCharacter.id, quantity: 12 },
              { characterId: secondCharacter.id, quantity: 0 },
            ],
          },
        ],
        totalCount: 1,
      }),
    );
    await mount();
    const tables = fixture.nativeElement.querySelectorAll('table') as NodeListOf<HTMLTableElement>;
    const total = tables[1].querySelector('tbody tr');
    expect(total?.textContent).toContain('12');
    expect(total?.textContent).toContain('0');
    expect(total?.textContent).toContain('--');
    expect(total?.textContent).toContain('12*');
    expect(total?.querySelector('[aria-label*="known subtotal"]')).not.toBeNull();
    expect(tables[1].querySelectorAll('thead th')).toHaveLength(5);
  });

  it('resets totals paging and ignores responses from an obsolete filter', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    const oldRequest = new Subject<{ items: never[]; totalCount: number }>();
    api.inventoryTotals.mockReturnValueOnce(oldRequest);
    page.totalsPage.set(1);
    page.loadTotals();
    vi.useFakeTimers();
    try {
      page.setTotalsFilter('ore');
      expect(page.totalsPage()).toBe(0);
      oldRequest.next({ items: [], totalCount: 99 });
      expect(page.totalsTotalCount()).toBe(0);
      await vi.advanceTimersByTimeAsync(250);
      expect(api.inventoryTotals).toHaveBeenLastCalledWith(25, 0, 'ore');
    } finally {
      vi.useRealTimers();
    }
  });

  it('does not repeat ordinary catalog attribution in holdings, totals or search controls', async () => {
    context.selectCharacter(firstCharacter.id);
    api.items.mockReturnValue(of([{ ...catalog[0], sourceProvider: 'FOREVERDB' }, catalog[1]]));
    api.inventoryTotals.mockReturnValue(
      of({
        items: [
          {
            itemId: 2770,
            name: 'Copper Ore',
            itemSourceProvider: 'FOREVERDB',
            recordedTotal: 12,
            characterCount: 1,
            knownCharacterCount: 1,
            totalCharacterCount: 1,
            hasUnknown: false,
            holdings: [{ characterId: firstCharacter.id, quantity: 12 }],
          },
        ],
        totalCount: 1,
      }),
    );
    await mount();
    expect(fixture.nativeElement.querySelectorAll('app-source-attribution')).toHaveLength(0);
    expect(fixture.nativeElement.querySelector('#catalog-item-search')).not.toBeNull();
    expect(api.items).not.toHaveBeenCalled();
  });

  it('clears unsaved protection only after confirmed discard', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.editSelectedQuantity(25);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);

    page.discardEdits();

    expect(confirm).toHaveBeenCalledWith('Discard unsaved inventory edits for this character?');
    expect(page.draftCount()).toBe(0);
    expect(context.hasUnsavedEdits()).toBe(false);
    confirm.mockRestore();
  });

  it('closes an inline editor when all edit-mode changes are cancelled', async () => {
    context.selectCharacter(firstCharacter.id);
    const page = await mount();
    page.startEditing({ id: 2770, name: 'Copper Ore' });
    page.editSelectedQuantity(25);
    page.bulkEditing.set(true);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    page.discardEdits();
    expect(page.editingItemId()).toBeNull();
    expect(page.quantityFor(2770)).toBe(12);
    confirm.mockRestore();
  });

  async function mount(): Promise<InventoryPage> {
    fixture = TestBed.createComponent(InventoryPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.componentInstance;
  }
});
