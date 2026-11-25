import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApiService } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-professions-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">
        Select a character to view personalized profession reference data.
      </section>
    }
    <div class="tabs">
      <button (click)="choose('Mining')">Mining</button>
      <button (click)="choose('Herbalism')">Herbalism</button>
    </div>
    @for (recipe of recipes(); track recipe.id) {
      <section class="panel">
        <strong>{{ recipe.name }}</strong>
        <p>
          Learned skill: {{ recipe.learnedSkill ?? 'Unknown' }} · Output:
          {{ recipe.outputQuantity ?? 'Unknown' }} {{ recipe.outputItemName ?? 'Unknown' }}
        </p>
        <small>{{ recipe.verificationStatus }} · {{ recipe.provenance }}</small>
        <button (click)="showMaterials(recipe.id)">Show materials</button>
        @if (selectedRecipe() === recipe.id) {
          @for (material of materials(); track material.itemId) {
            <div>{{ material.quantity }} × {{ material.name }}</div>
          }
        }
      </section>
    }
    <h2>Training and rank reference</h2>
    @for (reference of referenceData(); track reference.subjectKey) {
      <section class="panel">
        <strong>{{ reference.displayName }}</strong>
        <p>
          Minimum skill: {{ reference.minimumSkill ?? 'Unknown' }} · Rank cap:
          {{ reference.rankCap ?? 'Unknown' }}
        </p>
        <small>{{ reference.verificationStatus }} · {{ reference.provenance }}</small>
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
      .tabs {
        display: flex;
        gap: 8px;
        margin: 10px 0;
      }
    `,
  ],
})
export class ProfessionsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'professions')!;
  readonly context = inject(ApplicationContext);
  private readonly api = inject(ApiService);
  readonly profession = signal('Mining');
  readonly recipes = signal<
    Array<{
      id: string;
      name: string;
      learnedSkill: number | null;
      outputQuantity: number | null;
      outputItemName: string | null;
      verificationStatus: string;
      provenance: string;
    }>
  >([]);
  readonly selectedRecipe = signal<string | null>(null);
  readonly materials = signal<Array<{ itemId: number; name: string; quantity: number }>>([]);
  readonly referenceData = signal<
    Array<{
      subjectKey: string;
      displayName: string;
      minimumSkill: number | null;
      rankCap: number | null;
      verificationStatus: string;
      provenance: string;
    }>
  >([]);

  constructor() {
    this.load('Mining');
  }

  choose(profession: string) {
    this.profession.set(profession);
    this.load(profession);
  }

  showMaterials(recipeId: string) {
    this.selectedRecipe.set(recipeId);
    this.api.recipeMaterials(recipeId).subscribe({
      next: (value) => this.materials.set(value),
      error: () => this.materials.set([]),
    });
  }

  load(profession: string) {
    this.api.recipes(profession).subscribe({
      next: (value) => this.recipes.set(value),
      error: () => this.recipes.set([]),
    });
    this.api.professionReference(profession).subscribe({
      next: (value) => this.referenceData.set(value),
      error: () => this.referenceData.set([]),
    });
  }
}
