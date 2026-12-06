package com.wowcompanion.character.application;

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
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CharacterService implements CharacterInventoryRead, CharacterProfessionRead {
    public record InventoryTotalsPage(List<Map<String, Object>> items, long totalCount) {}

    public record CreateCharacterCommand(String name, List<ProfessionCommand> professions) {}
    public record ProfessionCommand(String profession, Integer skillLevel, Integer rankCap) {}
    public record ProfileProfession(String profession, Integer skillLevel, Integer rankCap,
                                    Integer targetSkill, String strategy, Boolean remove,
                                    Boolean clearGoal) {}
    public record ProfileUpdate(String name, List<ProfileProfession> professions) {}
    public record InventoryUpdate(Long itemId, Integer quantity, Boolean remove) {
        public InventoryUpdate(Long itemId, Integer quantity) {
            this(itemId, quantity, false);
        }
    }

    private static final Set<String> SUPPORTED_PROFESSIONS = Set.of("Mining", "Herbalism");
    private static final Set<String> GOAL_STRATEGIES = Set.of("Speed", "Economy", "Balanced");

    private final CharacterRepository repository;
    private final CatalogLookup catalog;

    public CharacterService(CharacterRepository repository, CatalogLookup catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> characters() {
        Map<Object, List<Map<String, Object>>> professionsByCharacter = new LinkedHashMap<>();
        for (Map<String, Object> profession : repository.listCharacterProfessions()) {
            Map<String, Object> skill = new LinkedHashMap<>(profession);
            Object characterId = skill.remove("characterId");
            professionsByCharacter.computeIfAbsent(characterId, key -> new ArrayList<>()).add(skill);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> character : repository.listCharacters()) {
            Map<String, Object> summary = new LinkedHashMap<>(character);
            summary.put("professions", professionsByCharacter.getOrDefault(character.get("id"), List.of()));
            result.add(summary);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> createCharacter(CreateCharacterCommand command) {
        validateName(command.name());
        validateProfessions(command.professions());
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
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

    @Override
    public Map<Long, CharacterInventoryRead.Entry> inventoryForCharacter(UUID characterId) {
        requireCharacter(characterId);
        List<Map<String, Object>> rows = repository.inventory(characterId);
        Set<Long> internalIds = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            internalIds.add(((Number) row.get("internalItemId")).longValue());
        }
        Map<Long, CatalogLookup.Item> items = catalog.findByInternalIds(internalIds);
        Map<Long, CharacterInventoryRead.Entry> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            CatalogLookup.Item item = items.get(((Number) row.get("internalItemId")).longValue());
            if (item == null) {
                throw new IllegalStateException("Inventory item identity is missing.");
            }
            Object timestamp = row.get("updatedAt");
            Instant updatedAt;
            if (timestamp == null) {
                updatedAt = null;
            } else if (timestamp instanceof Instant instant) {
                updatedAt = instant;
            } else if (timestamp instanceof java.time.OffsetDateTime offset) {
                updatedAt = offset.toInstant();
            } else if (timestamp instanceof java.util.Date date) {
                updatedAt = date.toInstant();
            } else {
                throw new IllegalStateException("Unexpected inventory timestamp type.");
            }
            Number quantity = (Number) row.get("quantity");
            result.put(item.canonicalId(), new CharacterInventoryRead.Entry(
                    quantity == null ? null : quantity.intValue(), updatedAt));
        }
        return Map.copyOf(result);
    }

    @Override
    public Map<String, Integer> professionSkillsForCharacter(UUID characterId) {
        requireCharacter(characterId);
        Map<String, Integer> skills = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.professions(characterId)) {
            Number level = (Number) row.get("skillLevel");
            if (level != null) skills.put((String) row.get("profession"), level.intValue());
        }
        return Map.copyOf(skills);
    }

    @Transactional
    public Map<String, Object> updateCharacter(UUID characterId, String name) {
        validateName(name);
        if (!repository.characterExists(characterId)) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }

        String trimmed = name.trim();
        repository.updateCharacter(characterId, trimmed);
        return Map.of("id", characterId, "name", trimmed);
    }

    @Transactional
    public Map<String, Object> updateProfile(UUID characterId, ProfileUpdate update) {
        if (update == null) {
            throw new InvalidRequestException("INVALID_PROFILE", "A profile update is required.");
        }
        validateName(update.name());
        if (update.professions() == null) {
            throw new InvalidRequestException("INVALID_PROFILE", "Profession updates are required.");
        }
        requireCharacter(characterId);
        Set<String> seen = new LinkedHashSet<>();
        for (ProfileProfession profession : update.professions()) {
            if (profession == null || profession.profession() == null) {
                throw new InvalidRequestException("INVALID_PROFESSION", "A profession is required.");
            }
            validateProfession(profession.profession());
            if (!seen.add(profession.profession())) {
                throw new InvalidRequestException("DUPLICATE_PROFESSION",
                        "A profession may only be selected once for a character.");
            }
            if (Boolean.TRUE.equals(profession.remove())) continue;
            if (profession.skillLevel() == null || profession.skillLevel() < 1
                    || profession.skillLevel() > 330) {
                throw new InvalidRequestException("INVALID_SKILL",
                        "A skill level from 1 to 330 is required.");
            }
            validateRankCap(profession.skillLevel(), profession.rankCap());
            if ((profession.targetSkill() == null) != (profession.strategy() == null)
                    || (Boolean.TRUE.equals(profession.clearGoal()) && profession.targetSkill() != null)
                    || (profession.targetSkill() != null
                    && (profession.targetSkill() < 1 || profession.targetSkill() > 330
                    || !GOAL_STRATEGIES.contains(profession.strategy())))) {
                throw new InvalidRequestException("INVALID_GOAL",
                        "A goal requires a target skill from 1 to 330 and a valid strategy.");
            }
        }
        repository.updateCharacter(characterId, update.name().trim());
        for (ProfileProfession profession : update.professions()) {
            if (Boolean.TRUE.equals(profession.remove())) {
                repository.removeProfession(characterId, profession.profession());
            } else {
                repository.upsertProfession(characterId, profession.profession(),
                        profession.skillLevel(), profession.rankCap());
                if (profession.targetSkill() != null) {
                    repository.upsertGoal(characterId, profession.profession(),
                            profession.targetSkill(), profession.strategy());
                } else if (Boolean.TRUE.equals(profession.clearGoal())) {
                    repository.removeGoal(characterId, profession.profession());
                }
            }
        }
        return Map.of("id", characterId, "name", update.name().trim());
    }

    @Transactional
    public void deleteCharacter(UUID characterId) {
        requireCharacter(characterId);
        repository.deleteCharacter(characterId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> inventoryTotals() {
        List<Map<String, Object>> rows = repository.inventoryTotals();
        Map<Object, List<Map<String, Object>>> holdingsByItem = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.inventoryHoldings()) {
            Map<String, Object> holding = new LinkedHashMap<>(row);
            Object itemId = holding.remove("internalItemId");
            holdingsByItem.computeIfAbsent(itemId, key -> new ArrayList<>()).add(holding);
        }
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
            entry.put("knownCharacterCount", row.get("knownCharacterCount"));
            entry.put("totalCharacterCount", row.get("totalCharacterCount"));
            entry.put("holdings", holdingsByItem.getOrDefault(id, List.of()));
            entry.put("itemSourceProvider", item.sourceProvider());
            result.add(entry);
        }
        result.sort((left, right) ->
                String.valueOf(left.get("name")).compareTo(String.valueOf(right.get("name"))));
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InventoryTotalsPage inventoryTotals(int limit, int offset, String search) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new InvalidRequestException("INVENTORY_TOTALS_PAGE_INVALID",
                    "Inventory totals pages must use a limit from 1 to 100 and a non-negative offset.");
        }
        String query = search == null ? "" : search.trim();
        List<Map<String, Object>> rows = repository.inventoryTotals(limit, offset, query);
        long totalCount = repository.inventoryTotalCount(query);
        List<Long> internalIds = rows.stream()
                .map(row -> row.get("internalItemId"))
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::longValue)
                .toList();
        Map<Long, CatalogLookup.Item> items = catalog.findByInternalIds(new LinkedHashSet<>(internalIds));
        Map<Object, List<Map<String, Object>>> holdingsByItem = new LinkedHashMap<>();
        for (Map<String, Object> row : repository.inventoryHoldings(internalIds)) {
            Map<String, Object> holding = new LinkedHashMap<>(row);
            Object itemId = holding.remove("internalItemId");
            holdingsByItem.computeIfAbsent(itemId, key -> new ArrayList<>()).add(holding);
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("internalItemId");
            if (!(id instanceof Number number)) continue;
            CatalogLookup.Item item = items.get(number.longValue());
            if (item == null) continue;
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("itemId", item.canonicalId());
            entry.put("name", item.name());
            entry.put("characterCount", row.get("characterCount"));
            entry.put("recordedTotal", row.get("recordedTotal"));
            entry.put("hasUnknown", row.get("hasUnknown"));
            entry.put("knownCharacterCount", row.get("knownCharacterCount"));
            entry.put("totalCharacterCount", row.get("totalCharacterCount"));
            entry.put("holdings", holdingsByItem.getOrDefault(id, List.of()));
            entry.put("itemSourceProvider", item.sourceProvider());
            result.add(entry);
        }
        return new InventoryTotalsPage(result, totalCount);
    }

    @Transactional
    public Map<String, Object> inventory(UUID characterId, long itemId, Integer quantity) {
        if (itemId <= 0) {
            throw new InvalidRequestException("INVALID_ITEM_ID",
                    "A positive catalog item identifier is required.");
        }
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

        Set<Long> canonicalIds = new LinkedHashSet<>();
        for (InventoryUpdate update : updates) {
            if (update == null || update.itemId() == null || update.itemId() <= 0) {
                throw new InvalidRequestException("INVALID_ITEM_ID",
                        "A positive catalog item identifier is required for every update.");
            }
            if (update.quantity() != null && update.quantity() < 0) {
                throw new InvalidRequestException("INVALID_QUANTITY",
                        "Inventory quantity cannot be negative.");
            }
            if (Boolean.TRUE.equals(update.remove()) && update.quantity() != null) {
                throw new InvalidRequestException("INVALID_INVENTORY_REMOVAL",
                        "A removal cannot also specify a quantity.");
            }
            if (!canonicalIds.add(update.itemId())) {
                throw new InvalidRequestException("DUPLICATE_INVENTORY_ITEM",
                        "Each catalog item may appear only once in a bulk update.");
            }
        }

        Map<Long, CatalogLookup.Item> items = catalog.findByCanonicalIds(canonicalIds);
        for (Long canonicalId : canonicalIds) {
            if (!items.containsKey(canonicalId)) {
                throw new InvalidRequestException("ITEM_NOT_IN_CATALOG",
                        "The item is not in the supported catalog.");
            }
        }
        for (InventoryUpdate update : updates) {
            CatalogLookup.Item item = items.get(update.itemId());
            if (Boolean.TRUE.equals(update.remove())) {
                repository.removeInventory(characterId, item.internalId());
            } else {
                repository.upsertInventory(characterId, item.internalId(), update.quantity());
            }
        }
        return Map.of("updated", updates.size());
    }

    @Transactional
    public Map<String, Object> profession(UUID characterId, String profession,
                                          Integer skillLevel, Integer rankCap) {
        validateProfession(profession);
        if (skillLevel == null || skillLevel < 1 || skillLevel > 330) {
            throw new InvalidRequestException("INVALID_SKILL",
                    "A skill level from 1 to 330 is required.");
        }
        validateRankCap(skillLevel, rankCap);
        requireCharacter(characterId);
        repository.upsertProfession(characterId, profession, skillLevel, rankCap);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("profession", profession);
        response.put("skillLevel", skillLevel);
        response.put("rankCap", rankCap);
        return response;
    }

    @Transactional
    public void removeProfession(UUID characterId, String profession) {
        validateProfession(profession);
        requireCharacter(characterId);
        repository.removeProfession(characterId, profession);
    }

    @Transactional
    public Map<String, Object> goal(UUID characterId, String profession,
                                    Integer targetSkill, String strategy) {
        validateProfession(profession);
        if (targetSkill == null || targetSkill < 1 || targetSkill > 330) {
            throw new InvalidRequestException("INVALID_TARGET",
                    "A target skill from 1 to 330 is required.");
        }
        String selectedStrategy = strategy == null || strategy.isBlank() ? "Balanced" : strategy;
        if (!GOAL_STRATEGIES.contains(selectedStrategy)) {
            throw new InvalidRequestException("INVALID_STRATEGY",
                    "Choose Speed, Economy or Balanced.");
        }
        requireCharacter(characterId);
        if (!repository.professionExists(characterId, profession)) {
            throw new ResourceNotFoundException("CHARACTER_PROFESSION_NOT_FOUND",
                    "The character does not have this profession.");
        }
        repository.upsertGoal(characterId, profession, targetSkill, selectedStrategy);
        return Map.of("profession", profession, "targetSkill", targetSkill,
                "strategy", selectedStrategy);
    }

    private void validateProfessions(List<ProfessionCommand> professions) {
        if (professions == null || professions.isEmpty()) {
            throw new InvalidRequestException("PROFESSION_REQUIRED",
                    "At least one profession and current skill level are required.");
        }
        Set<String> selectedProfessions = new LinkedHashSet<>();
        for (ProfessionCommand profession : professions) {
            if (profession == null || profession.profession() == null
                    || profession.skillLevel() == null
                    || profession.skillLevel() < 1 || profession.skillLevel() > 330) {
                throw new InvalidRequestException("INVALID_PROFESSION",
                        "Profession and a skill level from 1 to 330 are required.");
            }
            validateProfession(profession.profession());
            validateRankCap(profession.skillLevel(), profession.rankCap());
            if (!selectedProfessions.add(profession.profession())) {
                throw new InvalidRequestException("DUPLICATE_PROFESSION",
                        "A profession may only be selected once for a character.");
            }
        }
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new InvalidRequestException("NAME_REQUIRED", "A character name is required.");
        }
        if (name.trim().length() > 80) {
            throw new InvalidRequestException("INVALID_NAME",
                    "A character name cannot exceed 80 characters.");
        }
    }

    private static void validateProfession(String profession) {
        if (!SUPPORTED_PROFESSIONS.contains(profession)) {
            throw new InvalidRequestException("INVALID_PROFESSION",
                    "Only Mining and Herbalism are supported.");
        }
    }

    private static void validateRankCap(int skillLevel, Integer rankCap) {
        if (rankCap != null
                && (rankCap < 1 || rankCap > 330 || rankCap < skillLevel)) {
            throw new InvalidRequestException("INVALID_RANK_CAP",
                    "A rank cap must be between the current skill and 330.");
        }
    }

    private void requireCharacter(UUID characterId) {
        if (!repository.characterExists(characterId)) {
            throw new ResourceNotFoundException("CHARACTER_NOT_FOUND",
                    "The character could not be found.");
        }
    }
}
