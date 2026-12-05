package com.wowcompanion.character;

import com.wowcompanion.character.application.CharacterService;
import com.wowcompanion.character.application.CharacterService.CreateCharacterCommand;
import com.wowcompanion.character.application.CharacterService.InventoryUpdate;
import com.wowcompanion.character.application.CharacterService.ProfessionCommand;
import com.wowcompanion.character.application.CharacterService.ProfileProfession;
import com.wowcompanion.character.application.CharacterService.ProfileUpdate;
import com.wowcompanion.market.application.TkHistoryCleanup;
import com.wowcompanion.shared.application.ApplicationException;
import com.wowcompanion.synchronization.application.SyncDispatchLoop;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@SpringBootTest(properties = {
        "spring.datasource.password=unused-test-placeholder",
        "management.server.port=0"
})
class CharacterServiceIntegrityTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    private CharacterService service;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private SyncDispatchLoop syncDispatchLoop;

    @MockitoBean
    private TkHistoryCleanup tkHistoryCleanup;

    @BeforeEach
    void createIsolatedCatalogFixture() {
        jdbc.update("""
            INSERT INTO catalog_item (canonical_id, name, verification_status)
            VALUES (2770, 'CP03 Copper Ore', 'UNVERIFIED'),
                   (2840, 'CP03 Copper Bar', 'UNVERIFIED')
            """);
    }

    @AfterEach
    void removeIsolatedFixture() {
        dropTrigger("cp03_fail_inventory_insert", "inventory_entry");
        dropTrigger("cp03_fail_goal_delete", "character_goal");
        dropTrigger("cp03_fail_inventory_delete", "inventory_entry");
        dropTrigger("cp03_fail_profession_insert", "character_profession");
        jdbc.execute("DROP FUNCTION IF EXISTS cp03_fail_on_inventory_insert()");
        jdbc.execute("DROP FUNCTION IF EXISTS cp03_fail_on_goal_delete()");
        jdbc.execute("DROP FUNCTION IF EXISTS cp03_fail_on_inventory_delete()");
        jdbc.execute("DROP FUNCTION IF EXISTS cp03_fail_on_profession_insert()");
        jdbc.update("DELETE FROM character_profile WHERE name LIKE 'CP03 Test %'");
        jdbc.update("DELETE FROM catalog_item WHERE canonical_id IN (2770, 2840)");
    }

    @Test
    void characterMutationsRetainServiceTransactionBoundaries() throws NoSuchMethodException {
        assertTransactional("createCharacter", CreateCharacterCommand.class);
        assertTransactional("updateCharacter", UUID.class, String.class);
        assertTransactional("updateProfile", UUID.class, ProfileUpdate.class);
        assertTransactional("deleteCharacter", UUID.class);
        assertTransactional("inventory", UUID.class, long.class, Integer.class);
        assertTransactional("inventoryBulk", UUID.class, List.class);
        assertTransactional("profession", UUID.class, String.class, Integer.class, Integer.class);
        assertTransactional("removeProfession", UUID.class, String.class);
        assertTransactional("goal", UUID.class, String.class, Integer.class, String.class);
    }

    @Test
    void profileUpdateIsAtomicAndCharacterScoped() {
        UUID first = createCharacter("CP03 Test profile first");
        UUID second = createCharacter("CP03 Test profile second");
        service.goal(first, "Mining", 50, "Balanced");
        service.goal(second, "Mining", 60, "Speed");
        service.inventory(first, 2770, 9);
        createTrigger("cp03_fail_goal_delete", "character_goal",
                "cp03_fail_on_goal_delete", "RAISE EXCEPTION 'synthetic goal failure';");
        ProfileUpdate update = new ProfileUpdate("CP03 Test profile changed", List.of(
                new ProfileProfession("Herbalism", 20, null, null, null, false, false),
                new ProfileProfession("Mining", null, null, null, null, true, false)));

        assertThrows(DataAccessException.class, () -> service.updateProfile(first, update));
        assertEquals("CP03 Test profile first", jdbc.queryForObject(
                "SELECT name FROM character_profile WHERE id = ?", String.class, first));
        assertEquals(1, count("SELECT COUNT(*) FROM character_profession WHERE character_id = ?", first));
        assertEquals(1, count("SELECT COUNT(*) FROM character_goal WHERE character_id = ?", first));
        dropTrigger("cp03_fail_goal_delete", "character_goal");

        service.updateProfile(first, update);
        assertEquals("CP03 Test profile changed", jdbc.queryForObject(
                "SELECT name FROM character_profile WHERE id = ?", String.class, first));
        assertEquals(1, count("SELECT COUNT(*) FROM character_profession WHERE character_id = ? AND profession = 'Herbalism'", first));
        assertEquals(0, count("SELECT COUNT(*) FROM character_goal WHERE character_id = ?", first));
        assertEquals(1, count("SELECT COUNT(*) FROM character_goal WHERE character_id = ? AND target_skill = 60", second));
        assertEquals(9, jdbc.queryForObject("SELECT quantity FROM inventory_entry WHERE character_id = ?",
                Integer.class, first));
    }

    @Test
    void profileUpdatePreservesUnknownGoalsAndCanExplicitlyClearExistingGoal() {
        UUID id = createCharacter("CP03 Test profile goals");
        service.goal(id, "Mining", 50, "Balanced");
        service.updateProfile(id, new ProfileUpdate("CP03 Test profile goals", List.of(
                new ProfileProfession("Mining", 25, 75, null, null, false, false))));
        assertEquals(1, count("SELECT COUNT(*) FROM character_goal WHERE character_id = ?", id));
        service.updateProfile(id, new ProfileUpdate("CP03 Test profile goals", List.of(
                new ProfileProfession("Mining", 25, 75, null, null, false, true))));
        assertEquals(0, count("SELECT COUNT(*) FROM character_goal WHERE character_id = ?", id));
        assertThrows(ApplicationException.class, () -> service.updateProfile(id,
                new ProfileUpdate("CP03 Test profile invalid", List.of(
                        new ProfileProfession("Mining", 76, 75, null, null, false, false)))));
        assertEquals("CP03 Test profile goals", jdbc.queryForObject(
                "SELECT name FROM character_profile WHERE id = ?", String.class, id));
    }

    @Test
    void characterCreationRollsBackProfileAndEarlierProfessionWrites() {
        createTrigger("cp03_fail_profession_insert", "character_profession",
                "cp03_fail_on_profession_insert", """
                    IF NEW.profession = 'Herbalism' THEN
                        RAISE EXCEPTION 'synthetic CP03 profession failure';
                    END IF;
                    RETURN NEW;
                    """);

        assertThrows(DataAccessException.class, () -> service.createCharacter(
                new CreateCharacterCommand("CP03 Test create rollback", List.of(
                        new ProfessionCommand("Mining", 1, 75),
                        new ProfessionCommand("Herbalism", 1, 75)))));

        assertEquals(0, count("SELECT COUNT(*) FROM character_profile WHERE name = ?",
                "CP03 Test create rollback"));
        assertEquals(0, count("""
                SELECT COUNT(*) FROM character_profession profession
                JOIN character_profile profile ON profile.id = profession.character_id
                WHERE profile.name = ?
                """, "CP03 Test create rollback"));
    }

    @Test
    void bulkInventoryRollsBackEarlierWritesWhenPersistenceFails() {
        UUID characterId = createCharacter("CP03 Test bulk rollback");
        createTrigger("cp03_fail_inventory_insert", "inventory_entry",
                "cp03_fail_on_inventory_insert", """
                    IF NEW.item_id = (SELECT id FROM catalog_item WHERE canonical_id = 2840) THEN
                        RAISE EXCEPTION 'synthetic CP03 inventory failure';
                    END IF;
                    RETURN NEW;
                    """);

        assertThrows(DataAccessException.class, () -> service.inventoryBulk(characterId, List.of(
                new InventoryUpdate(2770L, 7),
                new InventoryUpdate(2840L, 11))));

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_entry WHERE character_id = ?",
                Integer.class, characterId));
    }

    @Test
    void professionRemovalRollsBackIfGoalRemovalFails() {
        UUID characterId = createCharacter("CP03 Test profession rollback");
        service.goal(characterId, "Mining", 50, "Balanced");
        createTrigger("cp03_fail_goal_delete", "character_goal",
                "cp03_fail_on_goal_delete", """
                    RAISE EXCEPTION 'synthetic CP03 goal deletion failure';
                    """);

        assertThrows(DataAccessException.class,
                () -> service.removeProfession(characterId, "Mining"));

        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM character_profession
                WHERE character_id = ? AND profession = 'Mining'
                """, Integer.class, characterId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM character_goal
                WHERE character_id = ? AND profession = 'Mining'
                """, Integer.class, characterId));
    }

    @Test
    void characterDeletionRollsBackIfInventoryCascadeFails() {
        UUID characterId = createCharacter("CP03 Test delete rollback");
        service.inventory(characterId, 2770, 9);
        createTrigger("cp03_fail_inventory_delete", "inventory_entry",
                "cp03_fail_on_inventory_delete", """
                    RAISE EXCEPTION 'synthetic CP03 inventory deletion failure';
                    """);

        assertThrows(DataAccessException.class, () -> service.deleteCharacter(characterId));

        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM character_profile WHERE id = ?",
                Integer.class, characterId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_entry WHERE character_id = ?",
                Integer.class, characterId));
    }

    @Test
    void renamingCharacterPreservesProfessionRankCapGoalAndInventory() {
        UUID characterId = createCharacter("CP03 Test preserve data");
        service.goal(characterId, "Mining", 50, "Economy");
        service.inventory(characterId, 2770, 9);

        service.updateCharacter(characterId, "CP03 Test renamed");

        assertEquals(75, jdbc.queryForObject("""
                SELECT rank_cap FROM character_profession
                WHERE character_id = ? AND profession = 'Mining'
                """, Integer.class, characterId));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM character_goal
                WHERE character_id = ? AND profession = 'Mining'
                  AND target_skill = 50 AND strategy = 'Economy'
                """, Integer.class, characterId));
        assertEquals(9, jdbc.queryForObject("""
                SELECT quantity FROM inventory_entry
                WHERE character_id = ?
                """, Integer.class, characterId));
    }

    @Test
    void goalRemainsOwnedByItsCharacterAndAssignedProfession() {
        UUID miningCharacterId = createCharacter("CP03 Test goal owner");
        UUID herbalismCharacterId = (UUID) service.createCharacter(new CreateCharacterCommand(
                "CP03 Test other goal owner",
                List.of(new ProfessionCommand("Herbalism", 1, null)))).get("id");
        service.goal(miningCharacterId, "Mining", 50, "Balanced");

        assertThrows(ApplicationException.class,
                () -> service.goal(herbalismCharacterId, "Mining", 50, "Balanced"));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM character_goal
                WHERE character_id = ? AND profession = 'Mining'
                """, Integer.class, miningCharacterId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM character_goal WHERE character_id = ?
                """, Integer.class, herbalismCharacterId));
    }

    @Test
    void inventoryPreservesUnknownZeroAndCrossCharacterTotals() {
        UUID first = createCharacter("CP03 Test totals unknown");
        UUID second = createCharacter("CP03 Test totals known");
        service.inventory(first, 2770, null);
        service.inventory(second, 2770, 0);
        service.inventory(first, 2840, 0);
        service.inventory(second, 2840, 7);

        List<?> firstInventory = (List<?>) service.character(first).get("inventory");
        assertNull(quantityFor(firstInventory, 2770));
        assertEquals(0, quantityFor(firstInventory, 2840));

        List<?> totals = service.inventoryTotals();
        java.util.Map<?, ?> oreTotal = totalFor(totals, 2770);
        assertEquals(2L, ((Number) oreTotal.get("characterCount")).longValue());
        assertEquals(0L, ((Number) oreTotal.get("recordedTotal")).longValue());
        assertTrue((Boolean) oreTotal.get("hasUnknown"));

        java.util.Map<?, ?> barTotal = totalFor(totals, 2840);
        assertEquals(7L, ((Number) barTotal.get("recordedTotal")).longValue());
        assertFalse((Boolean) barTotal.get("hasUnknown"));

        java.util.Map<?, ?> oreEntry = inventoryFor(firstInventory, 2770);
        assertNotNull(oreEntry.get("updatedAt"));
    }

    @Test
    void inventoryCoverageIncludesMissingCharactersAndChangesWithProfilesAndQuantities() {
        jdbc.update("UPDATE catalog_item SET source_provider = 'FOREVERDB' WHERE canonical_id = 2770");
        UUID first = createCharacter("CP03 Test coverage first");
        UUID second = createCharacter("CP03 Test coverage second");
        service.inventory(first, 2770, 5);
        service.inventory(second, 2770, 7);
        java.util.Map<?, ?> total = totalFor(service.inventoryTotals(), 2770);
        assertEquals("FOREVERDB", total.get("itemSourceProvider"));
        assertEquals(12L, ((Number) total.get("recordedTotal")).longValue());
        assertFalse((Boolean) total.get("hasUnknown"));

        UUID missing = createCharacter("CP03 Test coverage missing");
        total = totalFor(service.inventoryTotals(), 2770);
        assertEquals(12L, ((Number) total.get("recordedTotal")).longValue());
        assertEquals(2L, ((Number) total.get("knownCharacterCount")).longValue());
        assertEquals(3L, ((Number) total.get("totalCharacterCount")).longValue());
        assertTrue((Boolean) total.get("hasUnknown"));
        assertEquals(2, ((List<?>) total.get("holdings")).size());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_entry WHERE character_id = ?", Integer.class, missing));

        service.inventory(missing, 2770, null);
        assertTrue((Boolean) totalFor(service.inventoryTotals(), 2770).get("hasUnknown"));
        service.inventory(missing, 2770, 0);
        assertFalse((Boolean) totalFor(service.inventoryTotals(), 2770).get("hasUnknown"));
        service.inventory(second, 2770, null);
        assertEquals(5L, ((Number) totalFor(service.inventoryTotals(), 2770).get("recordedTotal")).longValue());
        assertTrue((Boolean) totalFor(service.inventoryTotals(), 2770).get("hasUnknown"));
        service.deleteCharacter(second);
        total = totalFor(service.inventoryTotals(), 2770);
        assertFalse((Boolean) total.get("hasUnknown"));
        assertEquals(2L, ((Number) total.get("totalCharacterCount")).longValue());
        service.inventory(first, 2770, null);
        service.inventory(missing, 2770, null);
        total = totalFor(service.inventoryTotals(), 2770);
        assertNull(total.get("recordedTotal"));
        assertTrue((Boolean) total.get("hasUnknown"));
    }

    @Test
    void characterSummariesIncludeAssignedSkillsWithoutInventory() {
        UUID id = createCharacter("CP03 Test summary");
        java.util.Map<String, Object> summary = service.characters().stream()
                .filter(row -> id.equals(row.get("id"))).findFirst().orElseThrow();
        List<?> professions = (List<?>) summary.get("professions");
        assertEquals(1, professions.size());
        java.util.Map<?, ?> mining = (java.util.Map<?, ?>) professions.get(0);
        assertEquals("Mining", mining.get("profession"));
        assertEquals(1, ((Number) mining.get("skillLevel")).intValue());
        assertFalse(summary.containsKey("inventory"));
    }

    @Test
    void characterAndGoalMutationsRejectUnownedOrInvalidInputs() {
        UUID characterId = createCharacter("CP03 Test ownership");

        assertThrows(ApplicationException.class,
                () -> service.goal(UUID.randomUUID(), "Mining", 50, "Balanced"));
        assertThrows(ApplicationException.class,
                () -> service.goal(characterId, "Herbalism", 50, "Balanced"));
        assertThrows(ApplicationException.class,
                () -> service.goal(characterId, "Mining", 50, "Unknown"));
        assertThrows(ApplicationException.class,
                () -> service.profession(UUID.randomUUID(), "Mining", 50, 75));

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM character_goal WHERE character_id = ?",
                Integer.class, characterId));
    }

    private UUID createCharacter(String name) {
        Object id = service.createCharacter(new CreateCharacterCommand(name,
                List.of(new ProfessionCommand("Mining", 1, 75)))).get("id");
        return (UUID) id;
    }

    private void assertTransactional(String methodName, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Method method = CharacterService.class.getMethod(methodName, parameterTypes);
        assertNotNull(method.getAnnotation(Transactional.class), methodName);
    }

    private void createTrigger(String triggerName, String tableName,
                              String functionName, String functionBody) {
        jdbc.execute("""
            CREATE FUNCTION %s() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                %s
            END;
            $$
            """.formatted(functionName, functionBody));
        jdbc.execute("CREATE TRIGGER " + triggerName + " BEFORE "
                + ("inventory_entry".equals(tableName) && triggerName.endsWith("insert")
                        || "character_profession".equals(tableName)
                        ? "INSERT" : "DELETE")
                + " ON " + tableName + " FOR EACH ROW EXECUTE FUNCTION " + functionName + "()");
    }

    private void dropTrigger(String triggerName, String tableName) {
        jdbc.execute("DROP TRIGGER IF EXISTS " + triggerName + " ON " + tableName);
    }

    private int count(String sql, Object value) {
        return jdbc.queryForObject(sql, Integer.class, value);
    }

    private static Object quantityFor(List<?> entries, long itemId) {
        return inventoryFor(entries, itemId).get("quantity");
    }

    private static java.util.Map<?, ?> inventoryFor(List<?> entries, long itemId) {
        return entries.stream()
                .filter(java.util.Map.class::isInstance)
                .map(java.util.Map.class::cast)
                .filter(entry -> ((Number) entry.get("itemId")).longValue() == itemId)
                .findFirst()
                .orElseThrow();
    }

    private static java.util.Map<?, ?> totalFor(List<?> entries, long itemId) {
        return inventoryFor(entries, itemId);
    }
}
