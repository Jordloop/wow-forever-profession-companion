package com.wowcompanion.character;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.character.application.CharacterService;
import com.wowcompanion.character.persistence.CharacterRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CharacterServiceTest {
    private final CharacterRepository repository = mock(CharacterRepository.class);
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final CharacterService service = new CharacterService(repository, catalog);
    private final UUID characterId = UUID.randomUUID();

    @BeforeEach
    void characterExists() {
        when(repository.characterExists(characterId)).thenReturn(true);
    }

    @Test
    void characterCreationRequiresAtLeastOneSupportedProfession() {
        assertThrows(InvalidRequestException.class, () -> service.createCharacter(
                new CharacterService.CreateCharacterCommand("No professions", null)));
        assertThrows(InvalidRequestException.class, () -> service.createCharacter(
                new CharacterService.CreateCharacterCommand("No professions", List.of())));
        assertThrows(InvalidRequestException.class, () -> service.createCharacter(
                new CharacterService.CreateCharacterCommand("Unsupported profession", List.of(
                        new CharacterService.ProfessionCommand("Alchemy", 1, null)))));

        verifyNoInteractions(repository);
    }

    @Test
    void characterCreationPreservesUnknownRankCap() {
        service.createCharacter(new CharacterService.CreateCharacterCommand("Unknown cap", List.of(
                new CharacterService.ProfessionCommand("Mining", 240, null))));

        verify(repository).addProfession(any(UUID.class), eq("Mining"), eq(240), isNull(),
                any(java.time.Instant.class));
    }

    @Test
    void bulkInventoryUsesOneBatchedCatalogLookupBeforeWriting() {
        when(catalog.findByCanonicalIds(Set.of(2770L, 2840L))).thenReturn(Map.of(
                2770L, new CatalogLookup.Item(1, 2770, "Copper Ore"),
                2840L, new CatalogLookup.Item(2, 2840, "Copper Bar")));

        Map<String, Object> response = service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, 0),
                new CharacterService.InventoryUpdate(2840L, null)));

        assertEquals(2, response.get("updated"));
        verify(catalog).findByCanonicalIds(Set.of(2770L, 2840L));
        verify(catalog, never()).findInternalId(2770L);
        verify(catalog, never()).findInternalId(2840L);
        verify(repository).upsertInventory(characterId, 1, 0);
        verify(repository).upsertInventory(characterId, 2, null);
    }

    @Test
    void bulkInventorySeparatesRemovalFromUnknownAndZero() {
        when(catalog.findByCanonicalIds(Set.of(2770L, 2840L))).thenReturn(Map.of(
                2770L, new CatalogLookup.Item(1, 2770, "Copper Ore"),
                2840L, new CatalogLookup.Item(2, 2840, "Copper Bar")));
        service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, null, true),
                new CharacterService.InventoryUpdate(2840L, 0, false)));
        verify(repository).removeInventory(characterId, 1);
        verify(repository).upsertInventory(characterId, 2, 0);
        verify(repository, never()).upsertInventory(characterId, 1, null);
    }

    @Test
    void bulkInventoryRejectsRemovalWithQuantityBeforeWriting() {
        assertThrows(InvalidRequestException.class, () -> service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, 0, true))));
        verifyNoInteractions(catalog);
        verify(repository, never()).removeInventory(characterId, 1);
    }

    @Test
    void bulkInventoryRejectsInvalidRequestBeforeCatalogLookupOrWrites() {
        assertThrows(InvalidRequestException.class, () -> service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, 10),
                new CharacterService.InventoryUpdate(2840L, -1))));

        verifyNoInteractions(catalog);
        verify(repository, never()).upsertInventory(characterId, 1, 10);
    }

    @Test
    void bulkInventoryRejectsDuplicateItemsBeforeCatalogLookupOrWrites() {
        assertThrows(InvalidRequestException.class, () -> service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, 10),
                new CharacterService.InventoryUpdate(2770L, 20))));

        verifyNoInteractions(catalog);
        verify(repository, never()).upsertInventory(characterId, 1, 10);
    }

    @Test
    void bulkInventoryValidatesAllCatalogItemsBeforeWriting() {
        when(catalog.findByCanonicalIds(Set.of(2770L, 999999L))).thenReturn(Map.of(
                2770L, new CatalogLookup.Item(1, 2770, "Copper Ore")));

        assertThrows(InvalidRequestException.class, () -> service.inventoryBulk(characterId, List.of(
                new CharacterService.InventoryUpdate(2770L, 10),
                new CharacterService.InventoryUpdate(999999L, 20))));

        verify(catalog).findByCanonicalIds(Set.of(2770L, 999999L));
        verify(repository, never()).upsertInventory(characterId, 1, 10);
    }
}
