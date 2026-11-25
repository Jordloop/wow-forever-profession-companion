package com.wowcompanion.character.persistence;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface CharacterRepository {
    List<Map<String, Object>> listCharacters();

    Optional<Map<String, Object>> findCharacter(UUID id);

    void createCharacter(UUID id, String name, Timestamp now);

    void addProfession(UUID characterId, String profession, int skillLevel,
                       Integer rankCap, Timestamp now);

    void updateCharacter(UUID id, String name);

    boolean characterExists(UUID id);

    void deleteCharacter(UUID id);

    List<Map<String, Object>> professions(UUID characterId);

    List<Map<String, Object>> inventory(UUID characterId);

    List<Map<String, Object>> goals(UUID characterId);

    void upsertProfession(UUID characterId, String profession, int skill, Integer rankCap);

    void removeProfession(UUID characterId, String profession);

    void upsertGoal(UUID characterId, String profession, int target, String strategy);

    void upsertInventory(UUID characterId, long internalItemId, Integer quantity);

    List<Map<String, Object>> inventoryTotals();
}
