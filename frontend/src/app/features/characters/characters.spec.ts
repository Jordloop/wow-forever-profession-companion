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

  afterEach(() => vi.unstubAllGlobals());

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

  it('keeps the existing list visible when a later list request fails', () => {
    fixture.componentInstance.characters.set([miningCharacter]);
    api.characters.mockReturnValue(throwError(() => new Error('unavailable')));

    fixture.componentInstance.load();
    fixture.detectChanges();

    expect(fixture.componentInstance.characters()).toEqual([miningCharacter]);
    expect(fixture.nativeElement.textContent).toContain(
      'Characters could not be loaded. Try again.',
    );
    expect(fixture.nativeElement.textContent).not.toContain('No characters');
  });

  it('ignores stale character-list successes and failures', () => {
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
    fixture.componentInstance.editName = 'Renamed';

    fixture.componentInstance.rename(miningCharacter);
    fixture.detectChanges();

    expect(fixture.componentInstance.characterErrors()[miningCharacter.id]).toBe(
      'The character name could not be saved.',
    );
    expect(fixture.nativeElement.textContent).toContain('The character name could not be saved.');
  });
});
