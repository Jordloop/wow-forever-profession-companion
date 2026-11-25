package com.wowcompanion.api;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CompanionApiController {
    private final JdbcTemplate jdbc;

    public CompanionApiController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/catalog/items")
    public List<Map<String, Object>> items(@RequestParam(defaultValue = "") String q) {
        String sql = """
            SELECT canonical_id AS "id", name, vendor_sell_copper AS "vendorSellCopper",
                   retrieval_observed_at AS "retrievedAt", verification_status AS "verificationStatus"
            FROM catalog_item
            WHERE LOWER(name) LIKE LOWER(?)
            ORDER BY name
            """;
        return jdbc.queryForList(sql, "%" + q + "%");
    }

    @GetMapping("/catalog/recipes")
    public List<Map<String, Object>> recipes(@RequestParam(defaultValue = "") String profession) {
        String sql = """
            SELECT r.canonical_id AS "id", r.profession, r.name,
                   r.learned_skill AS "learnedSkill", r.output_quantity AS "outputQuantity",
                   i.canonical_id AS "outputItemId", i.name AS "outputItemName",
                   r.verification_status AS "verificationStatus", r.provenance
            FROM profession_recipe r
            LEFT JOIN catalog_item i ON i.id = r.output_item_id
            WHERE (? = '' OR r.profession = ?)
            ORDER BY r.learned_skill NULLS FIRST, r.name
            """;
        return jdbc.queryForList(sql, profession, profession);
    }

    @GetMapping("/markets/{itemId}")
    public Map<String, Object> market(@PathVariable long itemId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT i.canonical_id AS "id", i.name,
                   s.minimum_copper AS "minimumCopper", s.median_copper AS "medianCopper",
                   s.supply, s.observed_at AS "observedAt", s.retrieved_at AS "retrievedAt",
                   s.provenance, s.region, s.ruleset, s.faction
            FROM market_snapshot s
            JOIN catalog_item i ON i.id = s.item_id
            WHERE i.canonical_id = ?
            ORDER BY s.observed_at DESC LIMIT 1
            """, itemId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "MARKET_UNAVAILABLE",
                "No market snapshot is available for this item.");
        }
        return rows.get(0);
    }

    @GetMapping("/markets/{itemId}/history")
    public List<Map<String, Object>> history(@PathVariable long itemId) {
        return jdbc.queryForList("""
            SELECT observed_at AS "observedAt", minimum_copper AS "minimumCopper",
                   median_copper AS "medianCopper", maximum_copper AS "maximumCopper",
                   supply, provenance
            FROM market_history
            WHERE item_id = (SELECT id FROM catalog_item WHERE canonical_id = ?)
            ORDER BY observed_at DESC
            LIMIT 168
            """, itemId);
    }

    @GetMapping("/markets/watchlist")
    public List<Map<String, Object>> watchlist() {
        return jdbc.queryForList("""
            SELECT i.canonical_id AS "itemId", i.name,
                   s.minimum_copper AS "minimumCopper", s.median_copper AS "medianCopper",
                   s.observed_at AS "observedAt", s.retrieved_at AS "retrievedAt",
                   s.provenance
            FROM market_watchlist w
            JOIN catalog_item i ON i.id = w.item_id
            LEFT JOIN LATERAL (
                SELECT * FROM market_snapshot s
                WHERE s.item_id = w.item_id
                ORDER BY observed_at DESC LIMIT 1
            ) s ON TRUE
            ORDER BY i.name
            """);
    }

    @PutMapping("/markets/watchlist/{itemId}")
    public Map<String, Object> addWatchlist(@PathVariable long itemId) {
        int updated = jdbc.update("""
            INSERT INTO market_watchlist (item_id)
            SELECT id FROM catalog_item WHERE canonical_id = ?
            ON CONFLICT (item_id) DO NOTHING
            """, itemId);
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ITEM_NOT_IN_CATALOG",
                "The item is not in the supported catalog.");
        }
        return Map.of("itemId", itemId, "watched", true);
    }

    @DeleteMapping("/markets/watchlist/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeWatchlist(@PathVariable long itemId) {
        jdbc.update("""
            DELETE FROM market_watchlist
            WHERE item_id = (SELECT id FROM catalog_item WHERE canonical_id = ?)
            """, itemId);
    }

    @GetMapping("/sync/status")
    public List<Map<String, Object>> syncStatus() {
        return jdbc.queryForList("""
            SELECT workflow, status, last_attempt_at AS "lastAttemptAt",
                   last_success_at AS "lastSuccessAt", observed_at AS "observedAt",
                   next_eligible_at AS "nextEligibleAt", failure_reason AS "failureReason",
                   fixture_backed AS "fixtureBacked"
            FROM sync_workflow ORDER BY workflow
            """);
    }

    @PostMapping("/sync/{workflow}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> runSync(@PathVariable String workflow,
                                       @RequestParam(defaultValue = "false") boolean failure) {
        List<Map<String, Object>> workflows = jdbc.queryForList(
            "SELECT fixture_backed AS \"fixtureBacked\" FROM sync_workflow WHERE workflow = ?",
            workflow);
        if (workflows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SYNC_WORKFLOW_UNKNOWN",
                "The synchronization workflow is unknown.");
        }
        Instant now = Instant.now();
        if (failure) {
            jdbc.update("""
                INSERT INTO sync_attempt
                  (workflow, started_at, completed_at, status, failure_reason, fixture_backed)
                VALUES (?, ?, ?, 'FAILED', 'Synthetic provider failure fixture', TRUE)
                """, workflow, Timestamp.from(now), Timestamp.from(now));
            jdbc.update("""
                UPDATE sync_workflow
                SET last_attempt_at = NOW(),
                    status = 'FAILED',
                    failure_reason = 'Synthetic provider failure fixture'
                WHERE workflow = ?
                """, workflow);
            return Map.of("workflow", workflow, "status", "fixtureFailureRecorded",
                "fixtureBacked", true, "message", "Synthetic failure recorded; retained local data.");
        }
        jdbc.update("""
            INSERT INTO sync_attempt
              (workflow, started_at, completed_at, status, failure_reason, fixture_backed)
            VALUES (?, ?, ?, 'COMPLETED', NULL, TRUE)
            """, workflow, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
            UPDATE sync_workflow
            SET last_attempt_at = NOW(), last_success_at = NOW(), observed_at = NOW(),
                status = 'FIXTURE_VERIFIED', failure_reason = NULL
            WHERE workflow = ?
            """, workflow);
        return Map.of("workflow", workflow, "status", "fixtureRunComplete",
            "fixtureBacked", true, "message", "No live provider was called.");
    }

    @GetMapping("/sync/attempts")
    public List<Map<String, Object>> syncAttempts() {
        return jdbc.queryForList("""
            SELECT workflow, started_at AS "startedAt", completed_at AS "completedAt",
                   status, failure_reason AS "failureReason",
                   fixture_backed AS "fixtureBacked"
            FROM sync_attempt ORDER BY started_at DESC LIMIT 100
            """);
    }

    public record CharacterRequest(String name, List<ProfessionRequest> professions) {}
    public record ProfessionRequest(String profession, Integer skillLevel, Integer rankCap) {}

    @GetMapping("/characters")
    public List<Map<String, Object>> characters() {
        return jdbc.queryForList("""
            SELECT id, name, created_at AS "createdAt", updated_at AS "updatedAt"
            FROM character_profile ORDER BY name
            """);
    }

    @PostMapping("/characters")
    public Map<String, Object> createCharacter(@RequestBody CharacterRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NAME_REQUIRED",
                "A character name is required.");
        }
        if (request.professions() != null) {
            for (ProfessionRequest profession : request.professions()) {
                if (profession.profession() == null || profession.skillLevel() == null
                    || profession.skillLevel() < 1 || profession.skillLevel() > 330) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFESSION",
                        "Profession and a skill level from 1 to 330 are required.");
                }
                if (!profession.profession().equals("Mining")
                    && !profession.profession().equals("Herbalism")) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFESSION",
                        "Only Mining and Herbalism are supported.");
                }
            }
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
            INSERT INTO character_profile (id, name, created_at, updated_at)
            VALUES (?, ?, ?, ?)
            """, id, request.name().trim(), Timestamp.from(now), Timestamp.from(now));
        if (request.professions() != null) {
            for (ProfessionRequest profession : request.professions()) {
                if (profession.profession() == null || profession.skillLevel() == null
                    || profession.skillLevel() < 1 || profession.skillLevel() > 330) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFESSION",
                        "Profession and a skill level from 1 to 330 are required.");
                }
                jdbc.update("""
                    INSERT INTO character_profession
                      (character_id, profession, skill_level, rank_cap, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, profession.profession(), profession.skillLevel(),
                    profession.rankCap(), Timestamp.from(now));
            }
        }
        return Map.of("id", id, "name", request.name().trim());
    }

    @GetMapping("/characters/{characterId}")
    public Map<String, Object> character(@PathVariable UUID characterId) {
        List<Map<String, Object>> characters = jdbc.queryForList("""
            SELECT id, name, created_at AS "createdAt", updated_at AS "updatedAt"
            FROM character_profile WHERE id = ?
            """, characterId);
        if (characters.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CHARACTER_NOT_FOUND",
                "The character could not be found.");
        }
        Map<String, Object> result = new java.util.LinkedHashMap<>(characters.get(0));
        result.put("professions", jdbc.queryForList("""
            SELECT profession, skill_level AS "skillLevel", rank_cap AS "rankCap",
                   updated_at AS "updatedAt"
            FROM character_profession WHERE character_id = ? ORDER BY profession
            """, characterId));
        result.put("inventory", jdbc.queryForList("""
            SELECT i.canonical_id AS "itemId", i.name,
                   v.quantity, v.updated_at AS "updatedAt"
            FROM inventory_entry v JOIN catalog_item i ON i.id = v.item_id
            WHERE v.character_id = ? ORDER BY i.name
            """, characterId));
        result.put("goals", jdbc.queryForList("""
            SELECT profession, target_skill AS "targetSkill", strategy, updated_at AS "updatedAt"
            FROM character_goal WHERE character_id = ? ORDER BY profession
            """, characterId));
        return result;
    }

    @PutMapping("/characters/{characterId}")
    public Map<String, Object> updateCharacter(@PathVariable UUID characterId,
                                               @RequestBody Map<String, String> request) {
        String name = request.get("name");
        if (name == null || name.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NAME_REQUIRED",
                "A character name is required.");
        }
        int updated = jdbc.update("""
            UPDATE character_profile SET name = ?, updated_at = NOW()
            WHERE id = ?
            """, name.trim(), characterId);
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CHARACTER_NOT_FOUND",
                "The character could not be found.");
        }
        return Map.of("id", characterId, "name", name.trim());
    }

    @GetMapping("/inventory/totals")
    public List<Map<String, Object>> inventoryTotals() {
        return jdbc.queryForList("""
            SELECT i.canonical_id AS "itemId", i.name,
                   count(v.character_id) AS "characterCount",
                   sum(v.quantity) AS "recordedTotal",
                   bool_or(v.quantity IS NULL) AS "hasUnknown"
            FROM inventory_entry v
            JOIN catalog_item i ON i.id = v.item_id
            GROUP BY i.canonical_id, i.name
            ORDER BY i.name
            """);
    }

    @PutMapping("/characters/{characterId}/inventory/{itemId}")
    public Map<String, Object> inventory(@PathVariable UUID characterId,
                                         @PathVariable long itemId,
                                         @RequestBody Map<String, Integer> request) {
        Integer quantity = request.get("quantity");
        if (quantity != null && quantity < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUANTITY",
                "Inventory quantity cannot be negative.");
        }
        int characterExists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM character_profile WHERE id = ?", Integer.class, characterId);
        if (characterExists == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CHARACTER_NOT_FOUND",
                "The character could not be found.");
        }
        int itemExists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM catalog_item WHERE canonical_id = ?", Integer.class, itemId);
        if (itemExists == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ITEM_NOT_IN_CATALOG",
                "The item is not in the supported catalog.");
        }
        jdbc.update("""
            INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at)
            SELECT ?, id, ?, NOW() FROM catalog_item WHERE canonical_id = ?
            ON CONFLICT (character_id, item_id) DO UPDATE
              SET quantity = EXCLUDED.quantity, updated_at = NOW()
            """, characterId, quantity, itemId);
        return Map.of("itemId", itemId, "quantity",
            quantity == null ? "UNKNOWN" : quantity);
    }

    public record InventoryUpdate(long itemId, Integer quantity) {}

    @PutMapping("/characters/{characterId}/inventory")
    public Map<String, Object> inventoryBulk(@PathVariable UUID characterId,
                                              @RequestBody List<InventoryUpdate> updates) {
        if (updates == null || updates.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_INVENTORY_UPDATES",
                "At least one inventory update is required.");
        }
        int characterExists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM character_profile WHERE id = ?", Integer.class, characterId);
        if (characterExists == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CHARACTER_NOT_FOUND",
                "The character could not be found.");
        }
        for (InventoryUpdate update : updates) {
            if (update.quantity() != null && update.quantity() < 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUANTITY",
                    "Inventory quantity cannot be negative.");
            }
            int itemExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM catalog_item WHERE canonical_id = ?",
                Integer.class, update.itemId());
            if (itemExists == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "ITEM_NOT_IN_CATALOG",
                    "The item is not in the supported catalog.");
            }
            jdbc.update("""
                INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at)
                SELECT ?, id, ?, NOW() FROM catalog_item WHERE canonical_id = ?
                ON CONFLICT (character_id, item_id) DO UPDATE
                  SET quantity = EXCLUDED.quantity, updated_at = NOW()
                """, characterId, update.quantity(), update.itemId());
        }
        return Map.of("updated", updates.size());
    }

    @PutMapping("/characters/{characterId}/professions/{profession}")
    public Map<String, Object> profession(@PathVariable UUID characterId,
                                          @PathVariable String profession,
                                          @RequestBody Map<String, Object> request) {
        if (!profession.equals("Mining") && !profession.equals("Herbalism")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFESSION",
                "Only Mining and Herbalism are supported.");
        }
        if (!request.containsKey("skillLevel")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SKILL_REQUIRED",
                "A current skill level is required.");
        }
        int skill = ((Number) request.get("skillLevel")).intValue();
        if (skill < 1 || skill > 330) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SKILL",
                "A skill level from 1 to 330 is required.");
        }
        Integer rankCap = request.get("rankCap") == null
            ? null : ((Number) request.get("rankCap")).intValue();
        jdbc.update("""
            INSERT INTO character_profession
              (character_id, profession, skill_level, rank_cap, updated_at)
            VALUES (?, ?, ?, ?, NOW())
            ON CONFLICT (character_id, profession) DO UPDATE
              SET skill_level = EXCLUDED.skill_level,
                  rank_cap = EXCLUDED.rank_cap,
                  updated_at = NOW()
            """, characterId, profession, skill, rankCap);
        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("profession", profession);
        response.put("skillLevel", skill);
        response.put("rankCap", rankCap);
        return response;
    }

    @DeleteMapping("/characters/{characterId}/professions/{profession}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeProfession(@PathVariable UUID characterId,
                                 @PathVariable String profession) {
        jdbc.update("""
            DELETE FROM character_profession
            WHERE character_id = ? AND profession = ?
            """, characterId, profession);
        jdbc.update("""
            DELETE FROM character_goal
            WHERE character_id = ? AND profession = ?
            """, characterId, profession);
    }

    @PutMapping("/characters/{characterId}/goals/{profession}")
    public Map<String, Object> goal(@PathVariable UUID characterId,
                                    @PathVariable String profession,
                                    @RequestBody Map<String, Object> request) {
        if (!request.containsKey("targetSkill") || !(request.get("targetSkill") instanceof Number)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TARGET",
                "A target skill from 1 to 330 is required.");
        }
        int target = ((Number) request.get("targetSkill")).intValue();
        String strategy = String.valueOf(request.getOrDefault("strategy", "Balanced"));
        if (target < 1 || target > 330) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TARGET",
                "A target skill from 1 to 330 is required.");
        }
        jdbc.update("""
            INSERT INTO character_goal (character_id, profession, target_skill, strategy, updated_at)
            VALUES (?, ?, ?, ?, NOW())
            ON CONFLICT (character_id, profession) DO UPDATE
              SET target_skill = EXCLUDED.target_skill, strategy = EXCLUDED.strategy, updated_at = NOW()
            """, characterId, profession, target, strategy);
        return Map.of("profession", profession, "targetSkill", target, "strategy", strategy);
    }

    @DeleteMapping("/characters/{characterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCharacter(@PathVariable UUID characterId) {
        jdbc.update("DELETE FROM character_profile WHERE id = ?", characterId);
    }

    @GetMapping("/reference/corrections")
    public List<Map<String, Object>> corrections() {
        return jdbc.queryForList("""
            SELECT subject_type AS "subjectType", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_note AS "evidenceNote", precedence,
                   verification_status AS "verificationStatus",
                   created_at AS "createdAt", updated_at AS "updatedAt"
            FROM reference_correction ORDER BY subject_type, subject_key, field_name
            """);
    }

    @GetMapping("/reference/professions")
    public List<Map<String, Object>> professionReference(@RequestParam(defaultValue = "") String profession) {
        return jdbc.queryForList("""
            SELECT profession, subject_type AS "subjectType", subject_key AS "subjectKey",
                   display_name AS "displayName", minimum_skill AS "minimumSkill",
                   rank_cap AS "rankCap", verification_status AS "verificationStatus",
                   provenance
            FROM profession_reference
            WHERE (? = '' OR profession = ?)
            ORDER BY profession, subject_type, minimum_skill NULLS FIRST
            """, profession, profession);
    }

    @GetMapping("/catalog/recipes/{recipeId}/materials")
    public List<Map<String, Object>> recipeMaterials(@PathVariable String recipeId) {
        return jdbc.queryForList("""
            SELECT i.canonical_id AS "itemId", i.name, rm.quantity
            FROM profession_recipe r
            JOIN recipe_material rm ON rm.recipe_id = r.id
            JOIN catalog_item i ON i.id = rm.item_id
            WHERE r.canonical_id = ?
            ORDER BY i.name
            """, recipeId);
    }

    public record CorrectionRequest(String subjectType, String subjectKey, String fieldName,
                                    String correctedValue, String evidenceNote,
                                    String verificationStatus) {}

    @PutMapping("/reference/corrections")
    public Map<String, Object> correction(@RequestBody CorrectionRequest request) {
        if (request.subjectType() == null || request.subjectKey() == null
            || request.fieldName() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CORRECTION_FIELDS_REQUIRED",
                "Subject, key and field are required.");
        }
        jdbc.update("""
            INSERT INTO reference_correction
              (subject_type, subject_key, field_name, corrected_value, evidence_note,
               precedence, verification_status, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'MANUAL', ?, NOW(), NOW())
            ON CONFLICT (subject_type, subject_key, field_name) DO UPDATE
              SET corrected_value = EXCLUDED.corrected_value,
                  evidence_note = EXCLUDED.evidence_note,
                  verification_status = EXCLUDED.verification_status,
                  updated_at = NOW()
            """, request.subjectType(), request.subjectKey(), request.fieldName(),
            request.correctedValue(), request.evidenceNote(),
            request.verificationStatus() == null ? "UNVERIFIED" : request.verificationStatus());
        return Map.of("subjectType", request.subjectType(),
            "subjectKey", request.subjectKey(), "fieldName", request.fieldName(),
            "precedence", "MANUAL");
    }
}
