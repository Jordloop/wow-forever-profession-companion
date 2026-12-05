import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of, Subject, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService, type Character } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { CharactersPage } from './characters';

describe('CharactersPage', () => {
  let fixture: ComponentFixture<CharactersPage>;
  let context: ApplicationContext;
  const first: Character = {
    id: 'first',
    name: 'First',
    professions: [{ profession: 'Mining', skillLevel: 35, rankCap: 75 }],
    goals: [{ profession: 'Mining', targetSkill: 50, strategy: 'Balanced' }],
  };
  const second: Character = {
    id: 'second',
    name: 'Second',
    professions: [{ profession: 'Herbalism', skillLevel: 20, rankCap: null }],
    goals: [],
  };
  const api = {
    characters: vi.fn(),
    character: vi.fn(),
    createCharacter: vi.fn(),
    updateCharacterProfile: vi.fn(),
    deleteCharacter: vi.fn(),
  };
  beforeEach(async () => {
    localStorage.clear();
    vi.resetAllMocks();
    api.characters.mockReturnValue(of([first, second]));
    api.character.mockImplementation((id: string) => of(id === first.id ? first : second));
    api.createCharacter.mockReturnValue(of({ id: 'new', name: 'New' }));
    api.updateCharacterProfile.mockReturnValue(of({ id: first.id, name: 'Changed' }));
    api.deleteCharacter.mockReturnValue(of(null));
    await TestBed.configureTestingModule({
      imports: [CharactersPage],
      providers: [provideRouter([]), { provide: ApiService, useValue: api }],
    }).compileComponents();
    context = TestBed.inject(ApplicationContext);
    fixture = TestBed.createComponent(CharactersPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('renders dynamic professions and keeps selected, active and default independent', () => {
    const component = fixture.componentInstance;
    context.selectCharacter(first.id);
    component.setDefault(first);
    component.open(second);
    fixture.detectChanges();
    expect(component.selectedId()).toBe(second.id);
    expect(context.characterId()).toBe(first.id);
    expect(context.defaultCharacterId()).toBe(first.id);
    expect(fixture.nativeElement.textContent).toContain('Herbalism');
    expect(fixture.nativeElement.textContent).toContain('--');
    expect(fixture.nativeElement.querySelectorAll('.selected-row').length).toBe(1);
    component.setDefault(first);
    expect(context.defaultCharacterId()).toBeNull();
  });

  it('creates only selected professions and validates creation', () => {
    const component = fixture.componentInstance;
    component.startCreate();
    component.draftName = 'New';
    component.save();
    expect(component.error()).toContain('at least one profession');
    component.professionToAdd = 'Herbalism';
    component.addProfession();
    component.draftProfessions[0].skillLevel = 42;
    component.save();
    expect(api.createCharacter).toHaveBeenCalledWith('New', [
      { profession: 'Herbalism', skillLevel: 42, rankCap: null },
    ]);
  });

  it('saves name, addition, removal and goals in one request, preserving other characters', () => {
    const component = fixture.componentInstance;
    component.startEdit();
    component.draftName = 'Changed';
    component.draftProfessions[0].remove = true;
    component.professionToAdd = 'Herbalism';
    component.addProfession();
    component.draftProfessions[1].skillLevel = 25;
    component.draftProfessions[1].targetSkill = 80;
    component.draftProfessions[1].strategy = 'Economy';
    component.save();
    expect(api.updateCharacterProfile).toHaveBeenCalledTimes(1);
    expect(api.updateCharacterProfile).toHaveBeenCalledWith(first.id, 'Changed', [
      {
        profession: 'Mining',
        skillLevel: 35,
        rankCap: 75,
        targetSkill: 50,
        strategy: 'Balanced',
        remove: true,
        clearGoal: false,
      },
      {
        profession: 'Herbalism',
        skillLevel: 25,
        rankCap: null,
        targetSkill: 80,
        strategy: 'Economy',
        remove: false,
        clearGoal: false,
      },
    ]);
    expect(context.characterId()).toBeNull();
  });

  it('preserves known caps, unknown goals and omits unchanged professions', () => {
    const component = fixture.componentInstance;
    component.startEdit();
    component.draftProfessions[0].skillLevel = 76;
    component.save();
    expect(api.updateCharacterProfile).not.toHaveBeenCalled();
    expect(component.error()).toContain('rank cap');
    component.draftProfessions[0].skillLevel = 35;
    component.draftName = 'Changed';
    component.save();
    expect(api.updateCharacterProfile).toHaveBeenCalledWith(first.id, 'Changed', []);
  });

  it('explicitly clears an existing goal only when both fields are cleared', () => {
    const component = fixture.componentInstance;
    component.startEdit();
    component.draftProfessions[0].targetSkill = null;
    component.save();
    expect(api.updateCharacterProfile).not.toHaveBeenCalled();
    component.draftProfessions[0].strategy = null;
    component.save();
    expect(api.updateCharacterProfile.mock.calls[0][2][0].clearGoal).toBe(true);
  });

  it('undoes removal, cancels and retains drafts on failure without applying them to another character', () => {
    const component = fixture.componentInstance;
    api.updateCharacterProfile.mockReturnValue(throwError(() => new Error('unavailable')));
    component.startEdit();
    component.draftProfessions[0].remove = true;
    expect(component.pendingRemovals()).toBe(1);
    component.draftProfessions[0].remove = false;
    expect(component.pendingRemovals()).toBe(0);
    component.draftName = 'Unsaved';
    component.save();
    expect(component.editing()).toBe(true);
    expect(component.draftName).toBe('Unsaved');
    vi.stubGlobal(
      'confirm',
      vi.fn(() => false),
    );
    component.open(second);
    expect(component.selectedId()).toBe(first.id);
    component.cancel();
    component.open(second);
    expect(component.selectedId()).toBe(second.id);
    expect(component.detail()?.name).toBe('Second');
  });

  it('blocks leaving an editor and preserves it while a save is pending', () => {
    const pending = new Subject<{ id: string; name: string }>();
    api.updateCharacterProfile.mockReturnValue(pending);
    const component = fixture.componentInstance;
    component.startEdit();
    vi.stubGlobal(
      'confirm',
      vi.fn(() => false),
    );
    expect(component.canLeave()).toBe(false);
    component.save();
    expect(component.canLeave()).toBe(false);
    component.cancel();
    expect(component.editing()).toBe(true);
    pending.error(new Error('unavailable'));
    expect(component.error()).toContain('retained');
  });

  it('ignores stale detail responses and offers retry after failures', () => {
    const stale = new Subject<Character>();
    api.character
      .mockReturnValueOnce(stale)
      .mockReturnValueOnce(throwError(() => new Error('offline')));
    const component = fixture.componentInstance;
    component.open(second);
    component.open(first);
    stale.next(second);
    expect(component.detail()).toBeNull();
    expect(component.detailError()).toContain('could not be loaded');
    api.character.mockReturnValue(of(first));
    component.retryDetails();
    expect(component.detail()?.id).toBe(first.id);
  });

  it('keeps the previous list on failure and ignores stale list results', () => {
    const component = fixture.componentInstance;
    const stale = new Subject<Character[]>();
    api.characters.mockReturnValueOnce(stale).mockReturnValueOnce(of([second]));
    component.load();
    component.load();
    stale.next([first]);
    expect(component.characters()).toEqual([second]);
    api.characters.mockReturnValue(throwError(() => new Error('offline')));
    component.load();
    expect(component.characters()).toEqual([second]);
    expect(component.listError()).toContain('could not be loaded');
  });

  it('offers retry when another request invalidates the character list', () => {
    const pending = new Subject<Character[]>();
    api.characters.mockReturnValue(pending);
    const component = fixture.componentInstance;
    component.load();
    context.beginCharacterListRequest();
    pending.next([first]);
    expect(component.loading()).toBe(false);
    expect(component.listError()).toContain('Retry');
  });

  it('requires explicit activation before navigating to another character context', () => {
    const component = fixture.componentInstance;
    context.selectCharacter(first.id);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    vi.stubGlobal(
      'confirm',
      vi.fn(() => false),
    );
    component.viewWorkspace(second, 'inventory');
    expect(context.characterId()).toBe(first.id);
    expect(navigate).not.toHaveBeenCalled();
    vi.stubGlobal(
      'confirm',
      vi.fn(() => true),
    );
    component.viewWorkspace(second, 'inventory');
    expect(context.characterId()).toBe(second.id);
    expect(navigate).toHaveBeenCalledWith('/inventory');
  });

  it('requires confirmation before deletion', () => {
    const component = fixture.componentInstance;
    vi.stubGlobal(
      'confirm',
      vi.fn(() => false),
    );
    component.remove(first);
    expect(api.deleteCharacter).not.toHaveBeenCalled();
  });
});
