package com.wowcompanion.character.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface CharacterRepository {
    List<Map<String, Object>> listCharacters();

    List<Map<String, Object>> listCharacterProfessions();

    Optional<Map<String, Object>> findCharacter(UUID id);

    void createCharacter(UUID id, String name, Instant now);

    void addProfession(UUID characterId, String profession, int skillLevel,
                       Integer rankCap, Instant now);

    void updateCharacter(UUID id, String name);

    boolean characterExists(UUID id);

    boolean professionExists(UUID characterId, String profession);

    void deleteCharacter(UUID id);

    List<Map<String, Object>> professions(UUID characterId);

    List<Map<String, Object>> inventory(UUID characterId);

    List<Map<String, Object>> goals(UUID characterId);

    void upsertProfession(UUID characterId, String profession, int skill, Integer rankCap);

    void removeProfession(UUID characterId, String profession);

    void upsertGoal(UUID characterId, String profession, int target, String strategy);

    void removeGoal(UUID characterId, String profession);

    void upsertInventory(UUID characterId, long internalItemId, Integer quantity);

    void removeInventory(UUID characterId, long internalItemId);

    List<Map<String, Object>> inventoryTotals();

    List<Map<String, Object>> inventoryTotals(int limit, int offset, String search);

    long inventoryTotalCount(String search);

    List<Map<String, Object>> inventoryHoldings();

    List<Map<String, Object>> inventoryHoldings(List<Long> internalItemIds);
}
