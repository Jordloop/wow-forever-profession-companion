package com.wowcompanion.character.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.character.persistence.CharacterRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CharacterService {
    public record CreateCharacterCommand(String name, List<ProfessionCommand> professions) {}
    public record ProfessionCommand(String profession, Integer skillLevel, Integer rankCap) {}
    public record InventoryUpdate(long itemId, Integer quantity) {}

    private final CharacterRepository repository;
    private final CatalogLookup catalog;

    public CharacterService(CharacterRepository repository, CatalogLookup catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    public List<Map<String, Object>> characters() {
        return repository.listCharacters();
    }

    @Transactional
    public Map<String, Object> createCharacter(CreateCharacterCommand command) {
        if (command.name() == null || command.name().isBlank()) {
            throw new InvalidRequestException("NAME_REQUIRED", "A character name is required.");
        }
        if (command.professions() != null) {
            validateProfessions(command.professions());
        }
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        String name = command.name().trim();
        repository.createCharacter(id, name, now);
        if (command.professions() != null) {
            for (ProfessionCommand profession : command.professions()) {
                repository.addProfession(id, profession.profession(), profession.skillLevel(),
                        profession.rankCap(), now);
            }
        }
        return Map.of("id", id, "name", name);
    }

    public Map<String, Object> character(UUID characterId) {
        Optional<Map<String, Object>> row = repository.findCharacter(characterId);
        if (row.isEmpty()) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }
        Map<String, Object> result = new LinkedHashMap<>(row.get());

        List<Map<String, Object>> inventoryRows = repository.inventory(characterId);
        Set<Long> internalIds = new LinkedHashSet<>();
        for (Map<String, Object> inventory : inventoryRows) {
            Object id = inventory.get("internalItemId");
            if (id instanceof Number number) {
                internalIds.add(number.longValue());
            }
        }
        Map<Long, CatalogLookup.Item> items = catalog.findByInternalIds(internalIds);
        List<Map<String, Object>> inventory = new ArrayList<>();
        for (Map<String, Object> inventoryRow : inventoryRows) {
            Object id = inventoryRow.get("internalItemId");
            if (!(id instanceof Number number)) {
                continue;
            }
            CatalogLookup.Item item = items.get(number.longValue());
            if (item == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("itemId", item.canonicalId());
            entry.put("name", item.name());
            entry.put("quantity", inventoryRow.get("quantity"));
            entry.put("updatedAt", inventoryRow.get("updatedAt"));
            inventory.add(entry);
        }
        inventory.sort((left, right) ->
                String.valueOf(left.get("name")).compareTo(String.valueOf(right.get("name"))));

        result.put("professions", repository.professions(characterId));
        result.put("inventory", inventory);
        result.put("goals", repository.goals(characterId));
        return result;
    }

    @Transactional
    public Map<String, Object> updateCharacter(UUID characterId, String name) {
        if (name == null || name.isBlank()) {
            throw new InvalidRequestException("NAME_REQUIRED", "A character name is required.");
        }
        if (!repository.characterExists(characterId)) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }
        String trimmed = name.trim();
        repository.updateCharacter(characterId, trimmed);
        return Map.of("id", characterId, "name", trimmed);
    }

    @Transactional
    public void deleteCharacter(UUID characterId) {
        repository.deleteCharacter(characterId);
    }

    public List<Map<String, Object>> inventoryTotals() {
        List<Map<String, Object>> rows = repository.inventoryTotals();
        Set<Long> internalIds = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("internalItemId");
            if (id instanceof Number number) {
                internalIds.add(number.longValue());
            }
        }
        Map<Long, CatalogLookup.Item> items = catalog.findByInternalIds(internalIds);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("internalItemId");
            if (!(id instanceof Number number)) {
                continue;
            }
            CatalogLookup.Item item = items.get(number.longValue());
            if (item == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("itemId", item.canonicalId());
            entry.put("name", item.name());
            entry.put("characterCount", row.get("characterCount"));
            entry.put("recordedTotal", row.get("recordedTotal"));
            entry.put("hasUnknown", row.get("hasUnknown"));
            result.add(entry);
        }
        result.sort((left, right) ->
                String.valueOf(left.get("name")).compareTo(String.valueOf(right.get("name"))));
        return result;
    }

    @Transactional
    public Map<String, Object> inventory(UUID characterId, long itemId, Integer quantity) {
        if (quantity != null && quantity < 0) {
            throw new InvalidRequestException("INVALID_QUANTITY",
                    "Inventory quantity cannot be negative.");
        }
        if (!repository.characterExists(characterId)) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }
        Optional<Long> internalId = catalog.findInternalId(itemId);
        if (internalId.isEmpty()) {
            throw new InvalidRequestException("ITEM_NOT_IN_CATALOG",
                    "The item is not in the supported catalog.");
        }
        repository.upsertInventory(characterId, internalId.get(), quantity);
        return Map.of("itemId", itemId, "quantity", quantity == null ? "UNKNOWN" : quantity);
    }

    @Transactional
    public Map<String, Object> inventoryBulk(UUID characterId, List<InventoryUpdate> updates) {
        if (updates == null || updates.isEmpty()) {
            throw new InvalidRequestException("NO_INVENTORY_UPDATES",
                    "At least one inventory update is required.");
        }
        if (!repository.characterExists(characterId)) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }

        Map<Long, Long> internalIds = new LinkedHashMap<>();
        for (InventoryUpdate update : updates) {
            if (update.quantity() != null && update.quantity() < 0) {
                throw new InvalidRequestException("INVALID_QUANTITY",
                        "Inventory quantity cannot be negative.");
            }
            Optional<Long> internalId = catalog.findInternalId(update.itemId());
            if (internalId.isEmpty()) {
                throw new InvalidRequestException("ITEM_NOT_IN_CATALOG",
                        "The item is not in the supported catalog.");
            }
            internalIds.put(update.itemId(), internalId.get());
        }
        for (InventoryUpdate update : updates) {
            repository.upsertInventory(characterId, internalIds.get(update.itemId()),
                    update.quantity());
        }
        return Map.of("updated", updates.size());
    }

    @Transactional
    public Map<String, Object> profession(UUID characterId, String profession,
                                          Map<String, Object> request) {
        if (!"Mining".equals(profession) && !"Herbalism".equals(profession)) {
            throw new InvalidRequestException("INVALID_PROFESSION",
                    "Only Mining and Herbalism are supported.");
        }
        if (!request.containsKey("skillLevel")) {
            throw new InvalidRequestException("SKILL_REQUIRED",
                    "A current skill level is required.");
        }
        int skill = ((Number) request.get("skillLevel")).intValue();
        if (skill < 1 || skill > 330) {
            throw new InvalidRequestException("INVALID_SKILL",
                    "A skill level from 1 to 330 is required.");
        }
        Integer rankCap = request.get("rankCap") == null
                ? null : ((Number) request.get("rankCap")).intValue();
        repository.upsertProfession(characterId, profession, skill, rankCap);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("profession", profession);
        response.put("skillLevel", skill);
        response.put("rankCap", rankCap);
        return response;
    }

    @Transactional
    public void removeProfession(UUID characterId, String profession) {
        repository.removeProfession(characterId, profession);
    }

    @Transactional
    public Map<String, Object> goal(UUID characterId, String profession,
                                    Map<String, Object> request) {
        if (!request.containsKey("targetSkill") || !(request.get("targetSkill") instanceof Number)) {
            throw new InvalidRequestException("INVALID_TARGET",
                    "A target skill from 1 to 330 is required.");
        }
        int target = ((Number) request.get("targetSkill")).intValue();
        String strategy = String.valueOf(request.getOrDefault("strategy", "Balanced"));
        if (target < 1 || target > 330) {
            throw new InvalidRequestException("INVALID_TARGET",
                    "A target skill from 1 to 330 is required.");
        }
        repository.upsertGoal(characterId, profession, target, strategy);
        return Map.of("profession", profession, "targetSkill", target, "strategy", strategy);
    }

    private void validateProfessions(List<ProfessionCommand> professions) {
        for (ProfessionCommand profession : professions) {
            if (profession.profession() == null || profession.skillLevel() == null
                    || profession.skillLevel() < 1 || profession.skillLevel() > 330) {
                throw new InvalidRequestException("INVALID_PROFESSION",
                        "Profession and a skill level from 1 to 330 are required.");
            }
            if (!"Mining".equals(profession.profession())
                    && !"Herbalism".equals(profession.profession())) {
                throw new InvalidRequestException("INVALID_PROFESSION",
                        "Only Mining and Herbalism are supported.");
            }
        }
    }
}
