package com.wowcompanion.character.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCharacterRepository implements CharacterRepository {
    private final JdbcTemplate jdbc;

    public JdbcCharacterRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> listCharacters() {
        return jdbc.queryForList("""
            SELECT id, name, created_at AS "createdAt", updated_at AS "updatedAt"
            FROM character_profile ORDER BY name
            """);
    }

    @Override
    public List<Map<String, Object>> listCharacterProfessions() {
        return jdbc.queryForList("""
            SELECT character_id AS "characterId", profession, skill_level AS "skillLevel",
                   rank_cap AS "rankCap"
            FROM character_profession ORDER BY character_id, profession
            """);
    }

    @Override
    public Optional<Map<String, Object>> findCharacter(UUID id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, name, created_at AS "createdAt", updated_at AS "updatedAt"
            FROM character_profile WHERE id = ?
            """, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public void createCharacter(UUID id, String name, Instant now) {
        jdbc.update("""
            INSERT INTO character_profile (id, name, created_at, updated_at)
            VALUES (?, ?, ?, ?)
            """, id, name, Timestamp.from(now), Timestamp.from(now));
    }

    @Override
    public void addProfession(UUID characterId, String profession, int skillLevel,
                              Integer rankCap, Instant now) {
        jdbc.update("""
            INSERT INTO character_profession
              (character_id, profession, skill_level, rank_cap, updated_at)
            VALUES (?, ?, ?, ?, ?)
            """, characterId, profession, skillLevel, rankCap, Timestamp.from(now));
    }

    @Override
    public void updateCharacter(UUID id, String name) {
        jdbc.update("UPDATE character_profile SET name = ?, updated_at = NOW() WHERE id = ?", name, id);
    }

    @Override
    public boolean characterExists(UUID id) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM character_profile WHERE id = ?", Integer.class, id);
        return count != null && count > 0;
    }

    @Override
    public boolean professionExists(UUID characterId, String profession) {
        Integer count = jdbc.queryForObject("""
            SELECT COUNT(*) FROM character_profession
            WHERE character_id = ? AND profession = ?
            """, Integer.class, characterId, profession);
        return count != null && count > 0;
    }

    @Override
    public void deleteCharacter(UUID id) {
        jdbc.update("DELETE FROM character_profile WHERE id = ?", id);
    }

    @Override
    public List<Map<String, Object>> professions(UUID characterId) {
        return jdbc.queryForList("""
            SELECT profession, skill_level AS "skillLevel", rank_cap AS "rankCap",
                   updated_at AS "updatedAt"
            FROM character_profession WHERE character_id = ? ORDER BY profession
            """, characterId);
    }

    @Override
    public List<Map<String, Object>> inventory(UUID characterId) {
        return jdbc.queryForList("""
            SELECT item_id AS "internalItemId", quantity, updated_at AS "updatedAt"
            FROM inventory_entry
            WHERE character_id = ?
            ORDER BY item_id
            """, characterId);
    }

    @Override
    public List<Map<String, Object>> goals(UUID characterId) {
        return jdbc.queryForList("""
            SELECT profession, target_skill AS "targetSkill", strategy, updated_at AS "updatedAt"
            FROM character_goal WHERE character_id = ? ORDER BY profession
            """, characterId);
    }

    @Override
    public void upsertProfession(UUID characterId, String profession, int skill, Integer rankCap) {
        jdbc.update("""
            INSERT INTO character_profession
              (character_id, profession, skill_level, rank_cap, updated_at)
            VALUES (?, ?, ?, ?, NOW())
            ON CONFLICT (character_id, profession) DO UPDATE
              SET skill_level = EXCLUDED.skill_level,
                  rank_cap = EXCLUDED.rank_cap,
                  updated_at = NOW()
            """, characterId, profession, skill, rankCap);
    }

    @Override
    public void removeProfession(UUID characterId, String profession) {
        jdbc.update("DELETE FROM character_profession WHERE character_id = ? AND profession = ?",
                characterId, profession);
        jdbc.update("DELETE FROM character_goal WHERE character_id = ? AND profession = ?",
                    characterId, profession);
    }

    @Override
    public void upsertGoal(UUID characterId, String profession, int target, String strategy) {
        jdbc.update("""
            INSERT INTO character_goal (character_id, profession, target_skill, strategy, updated_at)
            VALUES (?, ?, ?, ?, NOW())
            ON CONFLICT (character_id, profession) DO UPDATE
              SET target_skill = EXCLUDED.target_skill, strategy = EXCLUDED.strategy, updated_at = NOW()
            """, characterId, profession, target, strategy);
    }

    @Override
    public void removeGoal(UUID characterId, String profession) {
        jdbc.update("DELETE FROM character_goal WHERE character_id = ? AND profession = ?",
            characterId, profession);
    }

    @Override
    public void upsertInventory(UUID characterId, long internalItemId, Integer quantity) {
        jdbc.update("""
            INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at)
            VALUES (?, ?, ?, NOW())
            ON CONFLICT (character_id, item_id) DO UPDATE
              SET quantity = EXCLUDED.quantity, updated_at = NOW()
            """, characterId, internalItemId, quantity);
    }

    @Override
    public void removeInventory(UUID characterId, long internalItemId) {
        jdbc.update("DELETE FROM inventory_entry WHERE character_id = ? AND item_id = ?",
                characterId, internalItemId);
    }

    @Override
    public List<Map<String, Object>> inventoryTotals() {
        return jdbc.queryForList("""
            SELECT v.item_id AS "internalItemId",
                   count(v.character_id) AS "characterCount",
                   sum(v.quantity) AS "recordedTotal",
                   count(v.quantity) < (SELECT count(*) FROM character_profile) AS "hasUnknown",
                   count(v.quantity) AS "knownCharacterCount",
                   (SELECT count(*) FROM character_profile) AS "totalCharacterCount"
            FROM inventory_entry v
            GROUP BY v.item_id
            ORDER BY v.item_id
            """);
    }

    @Override
    public List<Map<String, Object>> inventoryTotals(int limit, int offset, String search) {
        return jdbc.queryForList("""
            SELECT v.item_id AS "internalItemId",
                   count(v.character_id) AS "characterCount",
                   sum(v.quantity) AS "recordedTotal",
                   count(v.quantity) < (SELECT count(*) FROM character_profile) AS "hasUnknown",
                   count(v.quantity) AS "knownCharacterCount",
                   (SELECT count(*) FROM character_profile) AS "totalCharacterCount"
            FROM inventory_entry v
            JOIN catalog_item item ON item.id = v.item_id
            WHERE strpos(lower(item.name), lower(?)) > 0
            GROUP BY v.item_id, item.name, item.canonical_id
            ORDER BY lower(item.name), item.name, item.canonical_id
            LIMIT ? OFFSET ?
            """, search, limit, offset);
    }

    @Override
    public long inventoryTotalCount(String search) {
        Long count = jdbc.queryForObject("""
            SELECT count(DISTINCT v.item_id)
            FROM inventory_entry v
            JOIN catalog_item item ON item.id = v.item_id
            WHERE strpos(lower(item.name), lower(?)) > 0
            """, Long.class, search);
        return count == null ? 0 : count;
    }

    @Override
    public List<Map<String, Object>> inventoryHoldings() {
        return jdbc.queryForList("""
            SELECT item_id AS "internalItemId", character_id AS "characterId", quantity
            FROM inventory_entry ORDER BY item_id, character_id
            """);
    }

    @Override
    public List<Map<String, Object>> inventoryHoldings(List<Long> internalItemIds) {
        if (internalItemIds.isEmpty()) return List.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(
                internalItemIds.size(), "?"));
        return jdbc.queryForList("""
            SELECT item_id AS "internalItemId", character_id AS "characterId", quantity
            FROM inventory_entry
            WHERE item_id IN (%s)
            ORDER BY item_id, character_id
            """.formatted(placeholders), internalItemIds.toArray());
    }
}
