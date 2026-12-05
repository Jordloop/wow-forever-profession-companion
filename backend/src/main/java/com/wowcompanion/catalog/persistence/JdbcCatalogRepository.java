package com.wowcompanion.catalog.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.catalog.application.CatalogIdentityMapping;
import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ProviderSourceMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcCatalogRepository implements CatalogRepository, CatalogLookup, CatalogIdentityMapping {
    private final JdbcTemplate jdbc;

    public JdbcCatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> searchItems(String query) {
        return jdbc.queryForList(itemSelect() + """
            WHERE LOWER(name) LIKE LOWER(?)
            ORDER BY name, canonical_id
            """, "%" + query + "%");
    }

    @Override
    public List<Map<String, Object>> searchItems(String query, int limit, int offset) {
        return jdbc.queryForList(itemSelect() + """
            WHERE LOWER(name) LIKE LOWER(?)
            ORDER BY name, canonical_id
            LIMIT ? OFFSET ?
            """, "%" + query + "%", limit, offset);
    }

    @Override
    public List<Map<String, Object>> findItem(long canonicalId) {
        return jdbc.queryForList(itemSelect() + """
            WHERE canonical_id = ?
            """, canonicalId);
    }

    private static String itemSelect() {
        return """
            SELECT canonical_id AS "id", name, vendor_sell_copper AS "vendorSellCopper",
                   retrieved_at AS "retrievedAt", verification_status AS "verificationStatus",
                   source_provider AS "sourceProvider",
                   source_observed_at AS "sourceObservedAt",
                   source_license_metadata::text AS "sourceLicenseMetadata",
                   vendor_sell_source_provider AS "vendorSellSourceProvider",
                   vendor_sell_source_observed_at AS "vendorSellSourceObservedAt",
                   vendor_sell_retrieved_at AS "vendorSellRetrievedAt",
                   vendor_sell_license_metadata::text AS "vendorSellLicenseMetadata"
            FROM catalog_item
            """;
    }

    @Override
    public List<Map<String, Object>> searchRecipes(String profession) {
        return jdbc.queryForList("""
            SELECT r.canonical_id AS "id", r.profession, r.name,
                   r.learned_skill AS "learnedSkill", r.output_quantity AS "outputQuantity",
                   i.canonical_id AS "outputItemId", i.name AS "outputItemName",
                   i.source_provider AS "outputItemSourceProvider",
                   r.verification_status AS "verificationStatus", r.provenance,
                   r.source_provider AS "sourceProvider",
                   r.source_observed_at AS "sourceObservedAt", r.retrieved_at AS "retrievedAt",
                   r.source_license_metadata::text AS "sourceLicenseMetadata",
                   r.source_classification AS "sourceClassification",
                   r.training_requirements::text AS "trainingRequirements",
                   r.skill_orange AS "skillOrange", r.skill_yellow AS "skillYellow",
                   r.skill_green AS "skillGreen", r.skill_grey AS "skillGrey",
                   r.trade_skill_category AS "category",
                   r.trade_skill_category_parent AS "categoryParent",
                   r.output_quantity_min AS "outputQuantityMin",
                   r.output_quantity_max AS "outputQuantityMax"
            FROM profession_recipe r
            LEFT JOIN catalog_item i ON i.id = r.output_item_id
            WHERE (? = '' OR r.profession = ?)
            """, profession, profession);
    }

    @Override
    public List<Map<String, Object>> recipeMaterials(String recipeId) {
        return jdbc.queryForList("""
            SELECT r.profession, r.canonical_id AS "recipeId",
                   i.canonical_id AS "itemId", i.name, rm.quantity,
                   i.source_provider AS "itemSourceProvider",
                   i.source_observed_at AS "itemSourceObservedAt",
                   i.retrieved_at AS "itemRetrievedAt",
                   rm.verification_status AS "verificationStatus",
                   COALESCE(rm.provenance, r.provenance) AS provenance,
                   COALESCE(rm.source_provider, r.source_provider) AS "sourceProvider",
                   COALESCE(rm.source_observed_at, r.source_observed_at) AS "sourceObservedAt",
                   COALESCE(rm.retrieved_at, r.retrieved_at) AS "retrievedAt",
                   COALESCE(rm.source_license_metadata, r.source_license_metadata)::text
                       AS "sourceLicenseMetadata"
            FROM profession_recipe r
            JOIN recipe_material rm ON rm.recipe_id = r.id
            JOIN catalog_item i ON i.id = rm.item_id
            WHERE r.canonical_id = ?
            ORDER BY i.name, i.canonical_id
            """, recipeId);
    }

    @Override
    public void publish(CatalogPublication.Batch batch) {
        if ("FOREVERDB".equals(batch.provider())) {
            jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtext(?))",
                    Object.class,
                    "FOREVERDB:CATALOG");
        }
        for (CatalogPublication.Item item : batch.items()) {
            if ("FOREVERDB".equals(batch.provider())) {
                publishForeverDbItem(batch, item);
                continue;
            }
            jdbc.update("""
                INSERT INTO catalog_item
                    (canonical_id, name, vendor_sell_copper, retrieval_observed_at,
                     verification_status, source_observed_at, retrieved_at, source_provider)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (canonical_id) DO UPDATE
                  SET name = EXCLUDED.name,
                      vendor_sell_copper = EXCLUDED.vendor_sell_copper,
                      retrieval_observed_at = EXCLUDED.retrieval_observed_at,
                      verification_status = EXCLUDED.verification_status,
                      source_observed_at = EXCLUDED.source_observed_at,
                      retrieved_at = EXCLUDED.retrieved_at,
                      source_provider = EXCLUDED.source_provider
                """, item.canonicalId(), item.name(), item.vendorSellCopper(),
                    batch.retrievedAt(), item.verificationStatus(),
                    batch.sourceObservedAt(), batch.retrievedAt(), batch.provider());

            Long internalId = jdbc.queryForObject(
                    "SELECT id FROM catalog_item WHERE canonical_id = ?",
                    Long.class, item.canonicalId());
            int inserted = jdbc.update("""
                INSERT INTO provider_mapping (item_id, provider, provider_item_id)
                VALUES (?, ?, ?)
                ON CONFLICT (provider, provider_item_id) DO NOTHING
                """, internalId, batch.provider(), item.providerItemId());
            if (inserted == 0) {
                Long mappedItemId = jdbc.queryForObject("""
                    SELECT item_id FROM provider_mapping
                    WHERE provider = ? AND provider_item_id = ?
                    """, Long.class, batch.provider(), item.providerItemId());
                if (!internalId.equals(mappedItemId)) {
                    throw new IllegalStateException("Provider item mapping conflicts with catalog identity.");
                }
            }
        }
    }

    @Override
    public int publishRecipes(
            String provider,
            java.time.Instant sourceObservedAt,
            java.time.Instant retrievedAt,
            List<CatalogPublication.Recipe> recipes,
            Set<String> completedScopes) {
        Set<String> completedProfessions = new java.util.LinkedHashSet<>();
        for (String scope : completedScopes) {
            if (scope == null || !scope.matches("(Mining|Herbalism):recipes")) {
                throw new IllegalArgumentException("The completed recipe scope is invalid.");
            }
            completedProfessions.add(scope.substring(0, scope.indexOf(':')));
        }
        for (String profession : completedProfessions) {
            jdbc.update("""
                    DELETE FROM profession_recipe
                    WHERE source_provider = ? AND profession = ?
                    """, provider, profession);
        }

        int excluded = 0;
        for (CatalogPublication.Recipe recipe : recipes) {
            if (!completedScopes.contains(recipe.profession() + ":recipes")) {
                throw new IllegalArgumentException("A recipe was supplied outside its completed scope.");
            }
            Long outputItemId = internalIdForProviderItem(provider, recipe.outputProviderItemId());
            List<Long> materialIds = new java.util.ArrayList<>(recipe.materials().size());
            boolean allMapped = outputItemId != null;
            for (CatalogPublication.RecipeMaterial material : recipe.materials()) {
                Long itemId = internalIdForProviderItem(provider, material.providerItemId());
                if (itemId == null) {
                    allMapped = false;
                } else {
                    materialIds.add(itemId);
                }
            }
            if (!allMapped || materialIds.size() != recipe.materials().size()) {
                excluded++;
                continue;
            }

            String canonicalRecipeId = "FDB-" + recipe.providerRecipeId();
            if (canonicalRecipeId.length() > 64
                    || !canonicalRecipeId.matches("[A-Za-z0-9._-]{1,64}")) {
                excluded++;
                continue;
            }
            List<String> existing = jdbc.queryForList("""
                    SELECT source_provider FROM profession_recipe WHERE canonical_id = ?
                    """, String.class, canonicalRecipeId);
            if (!existing.isEmpty()) {
                throw new IllegalStateException(
                        "A ForeverDB recipe identity conflicts with an existing internal recipe.");
            }
            Integer outputQuantity = recipe.outputQuantityMin().equals(recipe.outputQuantityMax())
                    ? recipe.outputQuantityMin()
                    : null;
            Long recipeInternalId = jdbc.queryForObject("""
                    INSERT INTO profession_recipe
                        (canonical_id, profession, name, learned_skill, output_item_id,
                         output_quantity, verification_status, provenance, source_provider,
                         provider_recipe_id, source_observed_at, retrieved_at,
                         source_license_metadata, training_requirements, source_classification,
                         skill_orange, skill_yellow, skill_green, skill_grey,
                         trade_skill_category, trade_skill_category_parent,
                         output_quantity_min, output_quantity_max)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?,
                            ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING id
                    """, Long.class,
                    canonicalRecipeId,
                    recipe.profession(),
                    recipe.name(),
                    recipe.learnedSkill(),
                    outputItemId,
                    outputQuantity,
                    recipe.verificationStatus(),
                    recipe.provenance(),
                    provider,
                    recipe.providerRecipeId(),
                    timestamp(sourceObservedAt),
                    timestamp(retrievedAt),
                    ProviderSourceMetadata.toJson(recipe.sources()),
                    ProviderSourceMetadata.stringsToJson(recipe.trainingRequirements()),
                    recipe.sourceClassification(),
                    recipe.skillOrange(),
                    recipe.skillYellow(),
                    recipe.skillGreen(),
                    recipe.skillGrey(),
                    recipe.category(),
                    recipe.categoryParent(),
                    recipe.outputQuantityMin(),
                    recipe.outputQuantityMax());
            for (int index = 0; index < recipe.materials().size(); index++) {
                CatalogPublication.RecipeMaterial material = recipe.materials().get(index);
                jdbc.update("""
                        INSERT INTO recipe_material
                            (recipe_id, item_id, quantity, verification_status, provenance,
                             source_provider, source_observed_at, retrieved_at,
                             source_license_metadata)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                        """, recipeInternalId, materialIds.get(index), material.quantity(),
                        recipe.verificationStatus(), recipe.provenance(), provider,
                        timestamp(sourceObservedAt), timestamp(retrievedAt),
                        ProviderSourceMetadata.toJson(recipe.sources()));
            }
        }
        return excluded;
    }

    private Long internalIdForProviderItem(String provider, String providerItemId) {
        List<Long> itemIds = jdbc.queryForList("""
                SELECT item_id FROM provider_mapping
                WHERE provider = ? AND provider_item_id = ?
                """, Long.class, provider, providerItemId);
        return itemIds.isEmpty() ? null : itemIds.getFirst();
    }

    private void publishForeverDbItem(
            CatalogPublication.Batch batch, CatalogPublication.Item item) {
            List<Long> mappedItemIds = jdbc.queryForList("""
                    SELECT item_id FROM provider_mapping
                    WHERE provider = ? AND provider_item_id = ?
                    """, Long.class, batch.provider(), item.providerItemId());
            Long internalId;
            if (mappedItemIds.isEmpty()) {
                Long compatibleInternalId = matchingBlizzardIdentity(item);
                if (compatibleInternalId != null) {
                    internalId = compatibleInternalId;
                    publishForeverDbVendorSell(batch, item, internalId);
                } else {
                    internalId = jdbc.queryForObject("""
                            INSERT INTO catalog_item
                                (name, vendor_sell_copper, retrieval_observed_at, verification_status,
                                 source_observed_at, retrieved_at, source_provider,
                                 source_license_metadata, vendor_sell_source_provider,
                                 vendor_sell_source_observed_at, vendor_sell_retrieved_at,
                                 vendor_sell_license_metadata)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?::jsonb)
                            RETURNING id
                            """, Long.class,
                            item.name(),
                            item.vendorSellPricePresent() ? item.vendorSellCopper() : null,
                            timestamp(batch.retrievedAt()),
                            item.verificationStatus(),
                            timestamp(batch.sourceObservedAt()),
                            timestamp(batch.retrievedAt()),
                            batch.provider(),
                            ProviderSourceMetadata.toJson(item.sources()),
                            item.vendorSellPricePresent() ? batch.provider() : null,
                            item.vendorSellPricePresent()
                                    ? timestamp(batch.sourceObservedAt()) : null,
                            item.vendorSellPricePresent()
                                    ? timestamp(batch.retrievedAt()) : null,
                            item.vendorSellPricePresent()
                                    ? ProviderSourceMetadata.toJson(item.sources()) : null);
                }
                jdbc.update("""
                        INSERT INTO provider_mapping (item_id, provider, provider_item_id)
                        VALUES (?, ?, ?)
                        """, internalId, batch.provider(), item.providerItemId());
            } else {
                internalId = mappedItemIds.getFirst();
                jdbc.update("""
                        UPDATE catalog_item
                        SET name = CASE WHEN source_provider = 'FOREVERDB' THEN ? ELSE name END,
                            retrieval_observed_at = CASE
                                WHEN source_provider = 'FOREVERDB' THEN ? ELSE retrieval_observed_at END,
                            verification_status = CASE
                                WHEN source_provider = 'FOREVERDB' THEN ? ELSE verification_status END,
                            source_observed_at = CASE
                                WHEN source_provider = 'FOREVERDB' THEN ? ELSE source_observed_at END,
                            retrieved_at = CASE
                                WHEN source_provider = 'FOREVERDB' THEN ? ELSE retrieved_at END,
                            source_license_metadata = CASE
                                WHEN source_provider = 'FOREVERDB' THEN ?::jsonb
                                ELSE source_license_metadata END,
                            vendor_sell_copper = CASE
                                WHEN ? AND (vendor_sell_source_provider = 'FOREVERDB'
                                    OR vendor_sell_source_provider IS NULL
                                        AND vendor_sell_copper IS NULL)
                                THEN ? ELSE vendor_sell_copper END,
                            vendor_sell_source_provider = CASE
                                WHEN ? AND (vendor_sell_source_provider = 'FOREVERDB'
                                    OR vendor_sell_source_provider IS NULL
                                        AND vendor_sell_copper IS NULL)
                                THEN 'FOREVERDB' ELSE vendor_sell_source_provider END,
                            vendor_sell_source_observed_at = CASE
                                WHEN ? AND (vendor_sell_source_provider = 'FOREVERDB'
                                    OR vendor_sell_source_provider IS NULL
                                        AND vendor_sell_copper IS NULL)
                                THEN ? ELSE vendor_sell_source_observed_at END,
                            vendor_sell_retrieved_at = CASE
                                WHEN ? AND (vendor_sell_source_provider = 'FOREVERDB'
                                    OR vendor_sell_source_provider IS NULL
                                        AND vendor_sell_copper IS NULL)
                                THEN ? ELSE vendor_sell_retrieved_at END,
                            vendor_sell_license_metadata = CASE
                                WHEN ? AND (vendor_sell_source_provider = 'FOREVERDB'
                                    OR vendor_sell_source_provider IS NULL
                                        AND vendor_sell_copper IS NULL)
                                THEN ?::jsonb ELSE vendor_sell_license_metadata END
                        WHERE id = ?
                        """,
                        item.name(),
                        timestamp(batch.retrievedAt()),
                        item.verificationStatus(),
                        timestamp(batch.sourceObservedAt()),
                        timestamp(batch.retrievedAt()),
                        ProviderSourceMetadata.toJson(item.sources()),
                        item.vendorSellPricePresent(),
                        item.vendorSellCopper(),
                        item.vendorSellPricePresent(),
                        item.vendorSellPricePresent(),
                        timestamp(batch.sourceObservedAt()),
                        item.vendorSellPricePresent(),
                        timestamp(batch.retrievedAt()),
                        item.vendorSellPricePresent(),
                        ProviderSourceMetadata.toJson(item.sources()),
                        internalId);
        }
    }

    private void publishForeverDbVendorSell(
            CatalogPublication.Batch batch, CatalogPublication.Item item, long internalId) {
        if (!item.vendorSellPricePresent()) {
            return;
        }
        jdbc.update("""
                UPDATE catalog_item
                SET vendor_sell_copper = ?,
                    vendor_sell_source_provider = 'FOREVERDB',
                    vendor_sell_source_observed_at = ?,
                    vendor_sell_retrieved_at = ?,
                    vendor_sell_license_metadata = ?::jsonb
                WHERE id = ?
                  AND (vendor_sell_source_provider = 'FOREVERDB'
                       OR vendor_sell_source_provider IS NULL AND vendor_sell_copper IS NULL)
                """,
                item.vendorSellCopper(),
                timestamp(batch.sourceObservedAt()),
                timestamp(batch.retrievedAt()),
                ProviderSourceMetadata.toJson(item.sources()),
                internalId);
    }

    private Long matchingBlizzardIdentity(CatalogPublication.Item item) {
        if (item.providerItemId() == null
                || !item.providerItemId().matches("[1-9][0-9]{0,17}")) {
            return null;
        }
        List<Long> matches = jdbc.queryForList("""
                SELECT catalog.id
                FROM catalog_item catalog
                JOIN provider_mapping mapping ON mapping.item_id = catalog.id
                WHERE mapping.provider = 'BLIZZARD'
                  AND mapping.provider_item_id = ?
                  AND catalog.canonical_id::text = ?
                  AND LOWER(BTRIM(catalog.name)) = LOWER(BTRIM(?))
                """, Long.class, item.providerItemId(), item.providerItemId(), item.name());
        return matches.isEmpty() ? null : matches.getFirst();
    }

    @Override
    public Optional<Item> findByCanonicalId(long canonicalId) {
        return jdbc.query("""
            SELECT id, canonical_id, name, source_provider, source_observed_at, retrieved_at
            FROM catalog_item WHERE canonical_id = ?
            """,
            rs -> rs.next()
                    ? Optional.of(new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                            rs.getString("name"), rs.getString("source_provider"),
                            instant(rs, "source_observed_at"), instant(rs, "retrieved_at")))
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
            SELECT id, canonical_id, name, source_provider, source_observed_at, retrieved_at
            FROM catalog_item
            WHERE canonical_id IN (""" + placeholders + ")",
            rs -> {
                Map<Long, Item> result = new HashMap<>();
                while (rs.next()) {
                    result.put(rs.getLong("canonical_id"),
                            new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                                    rs.getString("name"), rs.getString("source_provider"),
                                    instant(rs, "source_observed_at"), instant(rs, "retrieved_at")));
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
            SELECT id, canonical_id, name, source_provider, source_observed_at, retrieved_at
            FROM catalog_item
            WHERE id IN (""" + placeholders + ")",
            rs -> {
                Map<Long, Item> result = new HashMap<>();
                while (rs.next()) {
                    result.put(rs.getLong("id"),
                            new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                                    rs.getString("name"), rs.getString("source_provider"),
                                    instant(rs, "source_observed_at"), instant(rs, "retrieved_at")));
                }
                return result;
            }, args);
    }

    @Override
    public Map<String, Item> findByProviderItemIds(String provider, Set<String> providerItemIds) {
        if (providerItemIds.isEmpty()) {
            return Collections.emptyMap();
        }

        String placeholders = placeholders(providerItemIds.size());
        Object[] args = new Object[providerItemIds.size() + 1];
        args[0] = provider;
        int index = 1;
        for (String providerItemId : providerItemIds) {
            args[index++] = providerItemId;
        }
        return jdbc.query("""
            SELECT mapping.provider_item_id, item.id, item.canonical_id, item.name,
                   item.source_provider, item.source_observed_at, item.retrieved_at,
                   item.vendor_sell_copper, item.vendor_sell_source_provider,
                   item.vendor_sell_retrieved_at
            FROM provider_mapping mapping
            JOIN catalog_item item ON item.id = mapping.item_id
            WHERE mapping.provider = ? AND mapping.provider_item_id IN (""" + placeholders + ")",
            rs -> {
                Map<String, Item> result = new HashMap<>();
                while (rs.next()) {
                    Object vendorSellValue = rs.getObject("vendor_sell_copper");
                    result.put(rs.getString("provider_item_id"),
                            new Item(rs.getLong("id"), rs.getLong("canonical_id"),
                                    rs.getString("name"), rs.getString("source_provider"),
                                    instant(rs, "source_observed_at"),
                                    instant(rs, "retrieved_at"),
                                    vendorSellValue instanceof Number number
                                            ? number.longValue() : null,
                                    rs.getString("vendor_sell_source_provider"),
                                    instant(rs, "vendor_sell_retrieved_at")));
                }
                return result;
            }, args);
    }

    @Override
    public Optional<String> findProviderItemId(String provider, long canonicalItemId) {
        List<String> ids = jdbc.queryForList("""
                SELECT mapping.provider_item_id
                FROM provider_mapping mapping
                JOIN catalog_item item ON item.id = mapping.item_id
                WHERE mapping.provider = ? AND item.canonical_id = ?
                ORDER BY mapping.provider_item_id
                LIMIT 2
                """, String.class, provider, canonicalItemId);
        if (ids.size() > 1) {
            throw new IllegalStateException("Multiple provider identities map to the same catalog item.");
        }
        return ids.stream().findFirst();
    }

    @Override
    public Map<Long, Set<String>> findProviderItemIds(String provider, Set<Long> canonicalItemIds) {
        if (canonicalItemIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Object[] args = new Object[canonicalItemIds.size() + 1];
        args[0] = provider;
        int index = 1;
        for (Long id : canonicalItemIds) {
            args[index++] = id;
        }
        return jdbc.query("""
                SELECT item.canonical_id, mapping.provider_item_id
                FROM provider_mapping mapping
                JOIN catalog_item item ON item.id = mapping.item_id
                WHERE mapping.provider = ? AND item.canonical_id IN ("""
                + placeholders(canonicalItemIds.size()) + ")", rs -> {
                    Map<Long, Set<String>> result = new HashMap<>();
                    while (rs.next()) {
                        result.computeIfAbsent(rs.getLong("canonical_id"), ignored -> new HashSet<>())
                                .add(rs.getString("provider_item_id"));
                    }
                    return result;
                }, args);
    }

    @Override
    @Transactional
    public void confirmTkIdentity(long providerItemId, long canonicalItemId) {
        if (providerItemId <= 0 || canonicalItemId <= 0) {
            throw new InvalidRequestException("TK_IDENTITY_INVALID", "Item identities must be positive.");
        }
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('tk-identity-mapping'))");
        String providerId = Long.toString(providerItemId);
        Map<String, Item> current = findByProviderItemIds("TK", Set.of(providerId));
        if (current.containsKey(providerId)) {
            if (current.get(providerId).canonicalId() == canonicalItemId) {
                return;
            }
            throw new InvalidRequestException("TK_IDENTITY_CONFLICT",
                    "This TK item is already mapped to a different catalog item.");
        }
        if (findProviderItemId("TK", canonicalItemId).isPresent()) {
            throw new InvalidRequestException("TK_IDENTITY_CONFLICT",
                    "This catalog item already has a different TK identity.");
        }
        int changed = jdbc.update("""
                INSERT INTO provider_mapping (item_id, provider, provider_item_id)
                SELECT id, 'TK', ? FROM catalog_item WHERE canonical_id = ?
                """, providerId, canonicalItemId);
        if (changed != 1) {
            throw new InvalidRequestException("ITEM_NOT_IN_CATALOG",
                    "The catalog item does not exist.");
        }
    }

    @Override
    public boolean recipeExists(String profession, String canonicalRecipeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM profession_recipe
                WHERE profession = ? AND canonical_id = ?
            )
            """, Boolean.class, profession, canonicalRecipeId));
    }

    @Override
    public boolean recipeMaterialExists(
            String profession, String canonicalRecipeId, long canonicalItemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM profession_recipe recipe
                JOIN recipe_material material ON material.recipe_id = recipe.id
                JOIN catalog_item item ON item.id = material.item_id
                WHERE recipe.profession = ?
                  AND recipe.canonical_id = ?
                  AND item.canonical_id = ?
            )
            """, Boolean.class, profession, canonicalRecipeId, canonicalItemId));
    }

    @Override
    public String professionForRecipe(String canonicalRecipeId) {
        List<String> professions = jdbc.queryForList("""
            SELECT DISTINCT profession FROM profession_recipe WHERE canonical_id = ?
            """, String.class, canonicalRecipeId);
        return professions.size() == 1 ? professions.getFirst() : null;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    private static java.time.Instant instant(
            java.sql.ResultSet resultSet, String column) throws java.sql.SQLException {
        java.time.OffsetDateTime value =
                resultSet.getObject(column, java.time.OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
