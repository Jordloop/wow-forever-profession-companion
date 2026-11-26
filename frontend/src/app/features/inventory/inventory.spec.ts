import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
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
      inventoryTotals: vi.fn(() => of([])),
      setInventory: vi.fn(() => of({})),
      setInventoryBulk: vi.fn(() => of({ updated: 0 })),
    };
    await TestBed.configureTestingModule({
      imports: [InventoryPage],
      providers: [ApplicationContext, { provide: ApiService, useValue: api }],
    }).compileComponents();
    context = TestBed.inject(ApplicationContext);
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
    api.character.mockReturnValueOnce(refresh);

    page.editItem(2770, 20);
    page.saveBulk();
    page.itemToAdd = catalog[1];
    page.addItem();
    fixture.detectChanges();

    expect(page.bulkEditing()).toBe(true);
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

  it('shows all-character coverage and preserves zero and missing holdings', async () => {
    context.setCharacters([
      { id: firstCharacter.id, name: firstCharacter.name },
      { id: secondCharacter.id, name: secondCharacter.name },
      { id: 'missing', name: 'Missing Character' },
    ]);
    context.selectCharacter(firstCharacter.id);
    api.inventoryTotals.mockReturnValue(
      of([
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
      ]),
    );
    await mount();
    const tables = fixture.nativeElement.querySelectorAll('table') as NodeListOf<HTMLTableElement>;
    const total = tables[1].querySelector('tbody tr');
    expect(total?.textContent).toContain('12');
    expect(total?.textContent).toContain('0');
    expect(total?.textContent).toContain('Unknown');
    expect(total?.textContent).toContain('2 / 3 known');
    expect(total?.textContent).toContain('Incomplete');
  });

  it('credits catalog item names in holdings, totals and the add-item control', async () => {
    context.selectCharacter(firstCharacter.id);
    api.items.mockReturnValue(of([{ ...catalog[0], sourceProvider: 'FOREVERDB' }, catalog[1]]));
    api.inventoryTotals.mockReturnValue(
      of([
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
      ]),
    );
    await mount();
    const link = 'app-source-attribution a[href="https://foreverdb.net"]';
    const tables = fixture.nativeElement.querySelectorAll('table') as NodeListOf<HTMLTableElement>;
    expect(tables[0].querySelector('tbody tr')?.querySelector(link)).not.toBeNull();
    expect(tables[1].querySelector('tbody tr')?.querySelector(link)).not.toBeNull();
    expect(fixture.nativeElement.querySelectorAll(link).length).toBeGreaterThanOrEqual(3);
    expect(tables[0].querySelectorAll('tbody tr')[1].querySelector(link)).toBeNull();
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

  async function mount(): Promise<InventoryPage> {
    fixture = TestBed.createComponent(InventoryPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.componentInstance;
  }
});
