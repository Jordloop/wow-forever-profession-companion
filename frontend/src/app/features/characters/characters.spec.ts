import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService, type Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { CharactersPage } from './characters';

describe('CharactersPage', () => {
  let fixture: ComponentFixture<CharactersPage>;
  let api: {
    characters: ReturnType<typeof vi.fn>;
    character: ReturnType<typeof vi.fn>;
    createCharacter: ReturnType<typeof vi.fn>;
    deleteCharacter: ReturnType<typeof vi.fn>;
    updateCharacter: ReturnType<typeof vi.fn>;
    setProfession: ReturnType<typeof vi.fn>;
    removeProfession: ReturnType<typeof vi.fn>;
    setGoal: ReturnType<typeof vi.fn>;
  };
  let context: ApplicationContext;

  const miningCharacter: Character = {
    id: 'mining-character',
    name: 'Mining Character',
    professions: [{ profession: 'Mining', skillLevel: 35, rankCap: 75 }],
    goals: [{ profession: 'Mining', targetSkill: 50, strategy: 'Balanced' }],
    inventory: [{ itemId: 2770, name: 'Copper Ore', quantity: 3, updatedAt: '2026-01-01' }],
  };

  const herbalismCharacter: Character = {
    id: 'herbalism-character',
    name: 'Herbalism Character',
    professions: [{ profession: 'Herbalism', skillLevel: 20, rankCap: null }],
    goals: [],
    inventory: [],
  };

  beforeEach(async () => {
    localStorage.clear();
    api = {
      characters: vi.fn(() => of([])),
      character: vi.fn((id: string) =>
        of(id === miningCharacter.id ? miningCharacter : herbalismCharacter),
      ),
      createCharacter: vi.fn(() => of({ id: 'new-character', name: 'New Character' })),
      deleteCharacter: vi.fn(() => of({})),
      updateCharacter: vi.fn(() => of({ id: miningCharacter.id, name: 'Renamed' })),
      setProfession: vi.fn(() => of({})),
      removeProfession: vi.fn(() => of({})),
      setGoal: vi.fn(() => of({})),
    };
    await TestBed.configureTestingModule({
      imports: [CharactersPage],
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(CharactersPage);
    context = TestBed.inject(ApplicationContext);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('requires an explicitly selected profession and submits only selected skills with unknown caps', () => {
    const component = fixture.componentInstance;
    expect(component.includeMining).toBe(false);
    expect(component.includeHerbalism).toBe(false);

    component.name = 'New Character';
    component.create();
    expect(api.createCharacter).not.toHaveBeenCalled();
    expect(component.error()).toBe('Select at least one profession.');

    component.includeHerbalism = true;
    component.herbalism = 42;
    component.create();
    expect(api.createCharacter).toHaveBeenCalledWith('New Character', [
      { profession: 'Herbalism', skillLevel: 42, rankCap: null },
    ]);
  });

  it('shows compact skills and opens creation on demand', () => {
    const component = fixture.componentInstance;
    component.characters.set([miningCharacter]);
    fixture.detectChanges();
    const row = fixture.nativeElement.querySelector('tbody tr') as HTMLTableRowElement;
    expect(row.textContent).toContain('35');
    expect(row.textContent).toContain('--');
    expect(fixture.nativeElement.querySelector('input[name="newCharacterName"]')).toBeNull();
    const button = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((item) => item.textContent?.includes('Create character'));
    button?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('input[name="newCharacterName"]')).not.toBeNull();
  });

  it('persists the startup default without changing it when the active character switches', () => {
    const characters = [
      { id: miningCharacter.id, name: miningCharacter.name },
      { id: herbalismCharacter.id, name: herbalismCharacter.name },
    ];
    context.setCharacters(characters, context.beginCharacterListRequest());
    fixture.componentInstance.characters.set([miningCharacter, herbalismCharacter]);
    context.selectCharacter(herbalismCharacter.id);

    fixture.componentInstance.setDefault(miningCharacter);
    expect(context.defaultCharacterId()).toBe(miningCharacter.id);
    expect(context.characterId()).toBe(herbalismCharacter.id);
    expect(localStorage.getItem('profession-companion.default-character-id')).toBe(
      miningCharacter.id,
    );

    const restartedContext = new ApplicationContext();
    restartedContext.setCharacters(characters, restartedContext.beginCharacterListRequest());
    expect(restartedContext.defaultCharacterId()).toBe(miningCharacter.id);
    expect(restartedContext.characterId()).toBe(miningCharacter.id);
  });

  it('supports no default and clears a deleted default character', () => {
    const characters = [
      { id: miningCharacter.id, name: miningCharacter.name },
      { id: herbalismCharacter.id, name: herbalismCharacter.name },
    ];
    context.setCharacters(characters, context.beginCharacterListRequest());
    context.setDefaultCharacter(miningCharacter.id);

    context.setCharacters(
      [{ id: herbalismCharacter.id, name: herbalismCharacter.name }],
      context.beginCharacterListRequest(),
    );
    expect(context.defaultCharacterId()).toBeNull();
    expect(context.characterId()).toBeNull();
    expect(localStorage.getItem('profession-companion.default-character-id')).toBeNull();
    expect(context.setDefaultCharacter(null)).toBe(true);

    const restartedContext = new ApplicationContext();
    restartedContext.setCharacters(
      [{ id: herbalismCharacter.id, name: herbalismCharacter.name }],
      restartedContext.beginCharacterListRequest(),
    );
    expect(restartedContext.characterId()).toBeNull();
  });

  it('keeps the existing list visible when a later list request fails', () => {
    fixture.componentInstance.characters.set([miningCharacter]);
    fixture.componentInstance.loaded.set(true);
    api.characters.mockReturnValue(throwError(() => new Error('unavailable')));

    fixture.componentInstance.load();
    fixture.detectChanges();

    expect(fixture.componentInstance.characters()).toEqual([miningCharacter]);
    expect(fixture.nativeElement.textContent).toContain(
      'Characters could not be loaded. Try again.',
    );
    expect(fixture.nativeElement.textContent).not.toContain('No characters');
  });

  it('retries a failed list and distinguishes initial failure from an empty result', () => {
    const component = fixture.componentInstance;
    component.characters.set([]);
    component.loaded.set(false);
    api.characters
      .mockReturnValueOnce(throwError(() => new Error('unavailable')))
      .mockReturnValueOnce(of([]));

    component.load();
    fixture.detectChanges();

    expect(component.loaded()).toBe(false);
    expect(component.listError()).toBe('Characters could not be loaded. Try again.');
    expect(fixture.nativeElement.textContent).not.toContain('No characters yet.');
    const retry = fixture.nativeElement.querySelector(
      'button[aria-label="Retry character list"]',
    ) as HTMLButtonElement | null;
    expect(retry).not.toBeNull();

    retry?.click();
    fixture.detectChanges();

    expect(component.loaded()).toBe(true);
    expect(component.characters()).toEqual([]);
    expect(component.listError()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('No characters yet.');
  });

  it('ignores a stale character-list failure after a newer success', () => {
    const stale = new Subject<Character[]>();
    const latest = new Subject<Character[]>();
    api.characters.mockReturnValueOnce(stale).mockReturnValueOnce(latest);

    fixture.componentInstance.load();
    fixture.componentInstance.load();
    latest.next([herbalismCharacter]);
    stale.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.characters()).toEqual([herbalismCharacter]);
    expect(context.characters().map((character) => character.id)).toEqual([herbalismCharacter.id]);
    expect(fixture.componentInstance.listError()).toBeNull();
    expect(context.characterListError()).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  it('does not let an older list success restore removed characters or clear another selection', () => {
    const stale = new Subject<Character[]>();
    const latest = new Subject<Character[]>();
    api.characters.mockReturnValueOnce(stale).mockReturnValueOnce(latest);
    const initial = [miningCharacter, herbalismCharacter];
    fixture.componentInstance.characters.set(initial);
    context.setCharacters(initial.map(({ id, name }) => ({ id, name })));
    context.selectCharacter(herbalismCharacter.id);

    fixture.componentInstance.load();
    fixture.componentInstance.load();
    latest.next([herbalismCharacter]);
    stale.next(initial);
    fixture.detectChanges();

    expect(fixture.componentInstance.characters()).toEqual([herbalismCharacter]);
    expect(context.characters().map(({ id, name }) => ({ id, name }))).toEqual([
      { id: herbalismCharacter.id, name: herbalismCharacter.name },
    ]);
    expect(context.characterId()).toBe(herbalismCharacter.id);
  });

  it('settles a workspace list request invalidated by a completed mutation', () => {
    const pendingList = new Subject<Character[]>();
    api.characters.mockReturnValue(pendingList);
    fixture.componentInstance.characters.set([miningCharacter]);
    context.setCharacters([miningCharacter]);
    context.selectCharacter(miningCharacter.id);
    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.editName = 'Renamed Mining Character';

    fixture.componentInstance.load();
    expect(fixture.componentInstance.loading()).toBe(true);

    api.updateCharacter.mockReturnValue(
      of({ ...miningCharacter, name: 'Renamed Mining Character' }),
    );
    fixture.componentInstance.rename(miningCharacter);
    pendingList.next([miningCharacter]);
    fixture.detectChanges();

    expect(fixture.componentInstance.loading()).toBe(false);
    expect(fixture.componentInstance.characters()[0].name).toBe('Renamed Mining Character');
    expect(context.characters()[0].name).toBe('Renamed Mining Character');
    expect(context.characterId()).toBe(miningCharacter.id);
  });

  it('ignores stale detail successes when a different character was opened later', () => {
    const stale = new Subject<Character>();
    const latest = new Subject<Character>();
    api.character.mockImplementation((id: string) => (id === miningCharacter.id ? stale : latest));
    fixture.componentInstance.characters.set([
      { id: miningCharacter.id, name: miningCharacter.name },
      { id: herbalismCharacter.id, name: herbalismCharacter.name },
    ]);

    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.open(herbalismCharacter);
    latest.next(herbalismCharacter);
    stale.next(miningCharacter);
    fixture.detectChanges();

    expect(fixture.componentInstance.expandedId()).toBe(herbalismCharacter.id);
    expect(fixture.componentInstance.editName).toBe(herbalismCharacter.name);
    expect(
      fixture.componentInstance.characters().find((item) => item.id === miningCharacter.id)
        ?.professions,
    ).toBeUndefined();
  });

  it('ignores stale detail failures after a newer character is opened', () => {
    const stale = new Subject<Character>();
    const latest = new Subject<Character>();
    api.character.mockImplementation((id: string) => (id === miningCharacter.id ? stale : latest));
    fixture.componentInstance.characters.set([miningCharacter, herbalismCharacter]);

    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.open(herbalismCharacter);
    latest.next(herbalismCharacter);
    stale.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.characterErrors()[miningCharacter.id]).toBeUndefined();
    expect(fixture.componentInstance.characterErrors()[herbalismCharacter.id]).toBeUndefined();
  });

  it('discards a pending detail response when the active character changes', () => {
    const pending = new Subject<Character>();
    api.character.mockReturnValue(pending);
    fixture.componentInstance.characters.set([miningCharacter, herbalismCharacter]);

    fixture.componentInstance.open(miningCharacter);
    context.selectCharacter(herbalismCharacter.id);
    fixture.detectChanges();
    pending.next(miningCharacter);
    fixture.detectChanges();

    expect(fixture.componentInstance.expandedId()).toBeNull();
    expect(fixture.componentInstance.editName).not.toBe(miningCharacter.name);
  });

  it('accepts a detail response when the selection changes to that same character', () => {
    const pending = new Subject<Character>();
    api.character.mockReturnValue(pending);
    fixture.componentInstance.characters.set([miningCharacter]);

    fixture.componentInstance.open(miningCharacter);
    context.selectCharacter(miningCharacter.id);
    fixture.detectChanges();
    pending.next(miningCharacter);
    fixture.detectChanges();

    expect(fixture.componentInstance.expandedId()).toBe(miningCharacter.id);
    expect(fixture.componentInstance.editName).toBe(miningCharacter.name);
  });

  it('does not expose cached editor values while another character detail is pending or failed', () => {
    const pendingHerbalism = new Subject<Character>();
    const cachedHerbalism: Character = {
      ...herbalismCharacter,
      goals: [{ profession: 'Herbalism', targetSkill: 80, strategy: 'Economy' }],
      inventory: [{ itemId: 2447, name: 'Peacebloom', quantity: 5, updatedAt: '2026-01-01' }],
    };
    api.character.mockImplementation((id: string) =>
      id === miningCharacter.id ? of(miningCharacter) : pendingHerbalism,
    );
    fixture.componentInstance.characters.set([miningCharacter, cachedHerbalism]);

    fixture.componentInstance.open(miningCharacter);
    fixture.detectChanges();
    expect(fixture.componentInstance.editName).toBe(miningCharacter.name);

    fixture.componentInstance.open(herbalismCharacter);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.editor')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Loading Herbalism Character');

    const goalKey = fixture.componentInstance.goalKey(herbalismCharacter.id, 'Herbalism');
    fixture.componentInstance.goalTargets[goalKey] = 40;
    vi.stubGlobal(
      'confirm',
      vi.fn(() => true),
    );
    fixture.componentInstance.rename(herbalismCharacter);
    fixture.componentInstance.saveProfession(herbalismCharacter, 'Herbalism');
    fixture.componentInstance.saveGoal(herbalismCharacter, 'Herbalism');
    fixture.componentInstance.removeProfession(herbalismCharacter, 'Herbalism');
    expect(api.updateCharacter).not.toHaveBeenCalled();
    expect(api.setProfession).not.toHaveBeenCalled();
    expect(api.setGoal).not.toHaveBeenCalled();
    expect(api.removeProfession).not.toHaveBeenCalled();

    pendingHerbalism.error(new Error('unavailable'));
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.editor')).toBeNull();
    expect(
      fixture.componentInstance.characters().find((item) => item.id === herbalismCharacter.id),
    ).toEqual(cachedHerbalism);
    fixture.componentInstance.rename(herbalismCharacter);
    fixture.componentInstance.saveProfession(herbalismCharacter, 'Herbalism');
    fixture.componentInstance.saveGoal(herbalismCharacter, 'Herbalism');
    fixture.componentInstance.removeProfession(herbalismCharacter, 'Herbalism');
    expect(api.updateCharacter).not.toHaveBeenCalled();
    expect(api.setProfession).not.toHaveBeenCalled();
    expect(api.setGoal).not.toHaveBeenCalled();
    expect(api.removeProfession).not.toHaveBeenCalled();
  });

  it('preserves known rank caps and associates goal mutations with the selected character profession', () => {
    const component = fixture.componentInstance;
    component.characters.set([miningCharacter]);
    component.open(miningCharacter);
    component.editMining = 70;
    component.saveProfession(miningCharacter, 'Mining');
    expect(api.setProfession).toHaveBeenCalledWith(miningCharacter.id, 'Mining', 70, 75);
    expect(component.characterNotices()[miningCharacter.id]).toBe('Mining skill saved.');

    const key = component.goalKey(miningCharacter.id, 'Mining');
    component.goalTargets[key] = 60;
    component.goalStrategies[key] = 'Economy';
    component.saveGoal(miningCharacter, 'Mining');
    expect(api.setGoal).toHaveBeenCalledWith(miningCharacter.id, 'Mining', 60, 'Economy');
    expect(component.characterNotices()[miningCharacter.id]).toBe('Mining goal saved.');

    component.saveGoal(miningCharacter, 'Herbalism');
    expect(api.setGoal).toHaveBeenCalledTimes(1);
    expect(component.characterErrors()[miningCharacter.id]).toContain(
      'only be saved for an assigned profession',
    );
  });

  it('does not clear a newer character selection when an older deletion completes', () => {
    const pendingDelete = new Subject<void>();
    api.deleteCharacter.mockReturnValue(pendingDelete);
    api.characters.mockReturnValue(of([herbalismCharacter]));
    fixture.componentInstance.characters.set([miningCharacter, herbalismCharacter]);
    context.setCharacters([
      { id: miningCharacter.id, name: miningCharacter.name },
      { id: herbalismCharacter.id, name: herbalismCharacter.name },
    ]);
    vi.stubGlobal(
      'confirm',
      vi.fn(() => true),
    );

    fixture.componentInstance.remove(miningCharacter);
    context.selectCharacter(herbalismCharacter.id);
    pendingDelete.next();
    fixture.detectChanges();

    expect(context.characterId()).toBe(herbalismCharacter.id);
    expect(context.characters().map((character) => character.id)).toEqual([herbalismCharacter.id]);
  });

  it('does not let a completed rename replace the details of a newly selected character', () => {
    const pendingRename = new Subject<Character>();
    api.updateCharacter.mockReturnValue(pendingRename);
    const characters = [miningCharacter, herbalismCharacter];
    fixture.componentInstance.characters.set(characters);
    context.setCharacters(characters.map(({ id, name }) => ({ id, name })));
    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.editName = 'Renamed Mining Character';

    fixture.componentInstance.rename(miningCharacter);
    context.selectCharacter(herbalismCharacter.id);
    fixture.detectChanges();
    fixture.componentInstance.open(herbalismCharacter);
    pendingRename.next({ ...miningCharacter, name: 'Renamed Mining Character' });
    fixture.detectChanges();

    expect(context.characterId()).toBe(herbalismCharacter.id);
    expect(fixture.componentInstance.expandedId()).toBe(herbalismCharacter.id);
    expect(fixture.componentInstance.editName).toBe(herbalismCharacter.name);
    expect(fixture.componentInstance.characters()[0].name).toBe('Renamed Mining Character');
  });

  it('keeps a delayed mutation failure attached to its original character', () => {
    const pendingRename = new Subject<Character>();
    api.updateCharacter.mockReturnValue(pendingRename);
    fixture.componentInstance.characters.set([miningCharacter, herbalismCharacter]);
    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.editName = 'Renamed Mining Character';

    fixture.componentInstance.rename(miningCharacter);
    context.selectCharacter(herbalismCharacter.id);
    fixture.detectChanges();
    fixture.componentInstance.open(herbalismCharacter);
    pendingRename.error(new Error('unavailable'));
    fixture.detectChanges();

    expect(context.characterId()).toBe(herbalismCharacter.id);
    expect(fixture.componentInstance.editName).toBe(herbalismCharacter.name);
    expect(fixture.componentInstance.characterErrors()[miningCharacter.id]).toBe(
      'The character name could not be saved.',
    );
    expect(fixture.componentInstance.characterErrors()[herbalismCharacter.id]).toBeUndefined();
  });

  it('surfaces character mutation failures against the character they belong to', () => {
    api.updateCharacter.mockReturnValue(throwError(() => new Error('unavailable')));
    fixture.componentInstance.characters.set([miningCharacter]);
    fixture.componentInstance.open(miningCharacter);
    fixture.componentInstance.editName = 'Renamed';

    fixture.componentInstance.rename(miningCharacter);
    fixture.detectChanges();

    expect(fixture.componentInstance.characterErrors()[miningCharacter.id]).toBe(
      'The character name could not be saved.',
    );
    expect(fixture.nativeElement.textContent).toContain('The character name could not be saved.');
  });
});
