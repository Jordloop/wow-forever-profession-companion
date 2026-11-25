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

    page.save();
    expect(page.saveError()).toBe('');
    expect(page.saveMessage()).toBe('Copper Ore quantity saved.');
    expect(page.draftCount()).toBe(0);
    expect(api.setInventory).toHaveBeenLastCalledWith(firstCharacter.id, 2770, 20);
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

  async function mount(): Promise<InventoryPage> {
    fixture = TestBed.createComponent(InventoryPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.componentInstance;
  }
});
