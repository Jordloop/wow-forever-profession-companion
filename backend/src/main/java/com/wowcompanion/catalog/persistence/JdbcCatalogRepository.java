package com.wowcompanion.catalog.persistence;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogLookup;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCatalogRepository implements CatalogRepository, CatalogLookup {
    private final JdbcTemplate jdbc;

    public JdbcCatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> searchItems(String query) {
        return jdbc.queryForList("""
            SELECT canonical_id AS "id", name, vendor_sell_copper AS "vendorSellCopper",
                   retrieval_observed_at AS "retrievedAt", verification_status AS "verificationStatus"
            FROM catalog_item
            WHERE LOWER(name) LIKE LOWER(?)
            ORDER BY name
            """, "%" + query + "%");
    }

    @Override
    public List<Map<String, Object>> searchRecipes(String profession) {
        return jdbc.queryForList("""
            SELECT r.canonical_id AS "id", r.profession, r.name,
                   r.learned_skill AS "learnedSkill", r.output_quantity AS "outputQuantity",
                   i.canonical_id AS "outputItemId", i.name AS "outputItemName",
                   r.verification_status AS "verificationStatus", r.provenance
            FROM profession_recipe r
            LEFT JOIN catalog_item i ON i.id = r.output_item_id
            WHERE (? = '' OR r.profession = ?)
            ORDER BY r.learned_skill NULLS FIRST, r.name
            """, profession, profession);
    }

    @Override
    public List<Map<String, Object>> recipeMaterials(String recipeId) {
        return jdbc.queryForList("""
            SELECT i.canonical_id AS "itemId", i.name, rm.quantity
            FROM profession_recipe r
            JOIN recipe_material rm ON rm.recipe_id = r.id
            JOIN catalog_item i ON i.id = rm.item_id
            WHERE r.canonical_id = ?
            ORDER BY i.name
            """, recipeId);
    }

    @Override
    public Optional<Item> findByCanonicalId(long canonicalId) {
        return jdbc.query("""
            SELECT id, canonical_id, name FROM catalog_item WHERE canonical_id = ?
            """,
            rs -> rs.next()
                    ? Optional.of(new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                            rs.getString("name")))
                    : Optional.empty(),
            canonicalId);
    }

    @Override
    public Optional<Long> findInternalId(long canonicalId) {
        List<Long> ids = jdbc.queryForList(
                "SELECT id FROM catalog_item WHERE canonical_id = ?", Long.class, canonicalId);
        return ids.isEmpty() ? Optional.empty() : Optional.of(ids.get(0));
    }

    @Override
    public Map<Long, Item> findByCanonicalIds(Set<Long> canonicalIds) {
        if (canonicalIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = placeholders(canonicalIds.size());
        Object[] args = canonicalIds.toArray();
        return jdbc.query("""
            SELECT id, canonical_id, name FROM catalog_item
            WHERE canonical_id IN (""" + placeholders + ")",
            rs -> {
                Map<Long, Item> result = new HashMap<>();
                while (rs.next()) {
                    result.put(rs.getLong("canonical_id"),
                            new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                                    rs.getString("name")));
                }
                return result;
            }, args);
    }

    @Override
    public Map<Long, Item> findByInternalIds(Set<Long> internalIds) {
        if (internalIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = placeholders(internalIds.size());
        Object[] args = internalIds.toArray();
        return jdbc.query("""
            SELECT id, canonical_id, name FROM catalog_item
            WHERE id IN (""" + placeholders + ")",
            rs -> {
                Map<Long, Item> result = new HashMap<>();
                while (rs.next()) {
                    result.put(rs.getLong("id"),
                            new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                                    rs.getString("name")));
                }
                return result;
            }, args);
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }
}
