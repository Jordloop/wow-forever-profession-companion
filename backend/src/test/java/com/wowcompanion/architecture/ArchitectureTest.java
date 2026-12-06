package com.wowcompanion.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Paths;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ArchitectureTest {
    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter().importPath(
                Paths.get("target/classes").toAbsolutePath().toString());
    }

    @Test
    void controllerClassesDoNotAccessPersistence() {
        long controllerCount = classes.stream()
                .filter(javaClass -> javaClass.isAnnotatedWith(RestController.class))
                .count();
        assertTrue(controllerCount >= 5);

        ArchRule rule = noClasses()
                .that().areAnnotatedWith(RestController.class)
                .should().dependOnClassesThat()
                .resideInAPackage("..persistence..")
                .because("REST controllers must delegate persistence work to application services");
        rule.check(classes);

        ArchRule jdbcRule = noClasses()
                .that().areAnnotatedWith(RestController.class)
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework.jdbc..",
                        "java.sql..",
                        "javax.sql..",
                        "jakarta.persistence..",
                        "org.springframework.data.repository..")
                .because("REST controllers must not execute JDBC or persistence APIs");
        jdbcRule.check(classes);

        assertTrue(classes.stream().noneMatch(javaClass ->
                javaClass.getName().startsWith("com.wowcompanion.api.")
                        && javaClass.isAnnotatedWith(RestController.class)),
                "the shared api package must not own capability endpoints");

        ArchRule controllerPlacementRule = classes()
                .that().areAnnotatedWith(RestController.class)
                .should().resideInAnyPackage(
                        "com.wowcompanion.catalog.api..",
                        "com.wowcompanion.market.api..",
                        "com.wowcompanion.character.api..",
                        "com.wowcompanion.reference.api..",
                        "com.wowcompanion.profitability.api..",
                        "com.wowcompanion.synchronization.api..",
                        "com.wowcompanion.security..")
                .because("REST controllers must be placed in capability api packages");
        controllerPlacementRule.check(classes);
    }

    @Test
    void jdbcTemplateIsRestrictedToPersistencePackages() {
        assertTrue(classes.stream().anyMatch(javaClass ->
                javaClass.getName().contains(".persistence.Jdbc")));

        ArchRule rule = noClasses()
                .that().resideOutsideOfPackages(
                        "com.wowcompanion.catalog.persistence..",
                        "com.wowcompanion.market.persistence..",
                        "com.wowcompanion.character.persistence..",
                        "com.wowcompanion.reference.persistence..",
                        "com.wowcompanion.synchronization.persistence..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework.jdbc..",
                        "java.sql..",
                        "javax.sql..",
                        "jakarta.persistence..",
                        "org.springframework.data.repository..")
                .because("only capability persistence implementations may execute JDBC or persistence APIs");
        rule.check(classes);
    }

    @Test
    void capabilityPersistencePackagesAreNotCrossAccessed() {
        assertTrue(classes.stream().anyMatch(javaClass ->
                javaClass.getName().contains(".catalog.persistence.")
                        && javaClass.getName().contains("JdbcCatalogRepository")));

        checkCrossPackage("catalog",
                "com.wowcompanion.market..",
                "com.wowcompanion.character..",
                "com.wowcompanion.reference..",
                "com.wowcompanion.synchronization..");
        checkCrossPackage("market",
                "com.wowcompanion.catalog..",
                "com.wowcompanion.character..",
                "com.wowcompanion.reference..",
                "com.wowcompanion.synchronization..");
        checkCrossPackage("character",
                "com.wowcompanion.catalog.persistence..",
                "com.wowcompanion.market..",
                "com.wowcompanion.reference..",
                "com.wowcompanion.synchronization..");
        checkCrossPackage("reference",
                "com.wowcompanion.catalog.persistence..",
                "com.wowcompanion.market.persistence..",
                "com.wowcompanion.character.persistence..",
                "com.wowcompanion.synchronization.persistence..");
        checkCrossPackage("synchronization",
                "com.wowcompanion.catalog.persistence..",
                "com.wowcompanion.market.persistence..",
                "com.wowcompanion.character.persistence..",
                "com.wowcompanion.reference.persistence..");
    }

    @Test
    void capabilityDependenciesAreAcyclicAndUseCatalogApplicationPort() {
        ArchRule catalogRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.catalog..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.market..",
                        "com.wowcompanion.character..",
                        "com.wowcompanion.synchronization..")
                .because("catalog must not depend on market, character, or synchronization");
        catalogRule.check(classes);
        assertCatalogReferenceContractsOnly(classes);

        ArchRule marketRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.market..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.character..",
                        "com.wowcompanion.reference..",
                        "com.wowcompanion.synchronization..")
                .because("market must not create capability cycles");
        marketRule.check(classes);

        ArchRule characterRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.character..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.market..",
                        "com.wowcompanion.reference..",
                        "com.wowcompanion.synchronization..")
                .because("character must not create capability cycles");
        characterRule.check(classes);

        assertTrue(classes.stream().anyMatch(javaClass ->
                javaClass.getName().equals(
                        "com.wowcompanion.catalog.application.CatalogLookup")));

        assertCatalogContractUseIsHonored(classes);

        ArchRule referenceInternalRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.reference..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.catalog..",
                        "com.wowcompanion.market..",
                        "com.wowcompanion.character..",
                        "com.wowcompanion.synchronization..")
                .because("reference must not access internal classes of other capabilities");
        referenceInternalRule.check(classes);

        assertSyncExportedContractsOnly(classes);
    }

    @Test
    void monolithicApiControllerIsRemoved() {
        assertTrue(classes.stream().noneMatch(javaClass ->
                javaClass.getName().endsWith("CompanionApiController")));
    }

    @Test
    void representativeProhibitedCatalogAndSharedApiDependenciesAreRejected() {
        JavaClasses fixtures = new ClassFileImporter().importPath(
                Paths.get("target/test-classes").toAbsolutePath().toString());

        assertThrows(AssertionError.class,
                () -> assertCatalogContractUseIsHonored(fixtures),
                "market/character must reject CatalogService and CatalogController dependencies");

        assertTrue(fixtures.stream().noneMatch(javaClass ->
                        javaClass.getName().startsWith(
                                "com.wowcompanion.architecture.legitimate.")
                                && javaClass.isAnnotatedWith(RestController.class)),
                "legitimate fixture selection must be explicit");
        assertTrue(fixtures.stream().anyMatch(javaClass ->
                        javaClass.getName().equals(
                                "com.wowcompanion.market.ForbiddenCatalogDependency")
                        || javaClass.getName().equals(
                                "com.wowcompanion.character.ForbiddenCatalogDependency")
                        || javaClass.getName().equals(
                                "com.wowcompanion.api.ForbiddenCapabilityController")),
                "representative prohibited fixture classes must be present");

        ArchRule sharedApiRule = noClasses()
                .that().areAnnotatedWith(RestController.class)
                .should().resideInAPackage("com.wowcompanion.api..")
                .because("shared api must not contain capability controllers");
        assertThrows(AssertionError.class, () -> sharedApiRule.check(fixtures),
                "representative shared-api controller must be rejected");

        ArchRule jdbcRule = noClasses()
                .that().resideOutsideOfPackages(
                        "com.wowcompanion.catalog.persistence..",
                        "com.wowcompanion.market.persistence..",
                        "com.wowcompanion.character.persistence..",
                        "com.wowcompanion.reference.persistence..",
                        "com.wowcompanion.synchronization.persistence..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework.jdbc..",
                        "java.sql..",
                        "javax.sql..",
                        "jakarta.persistence..",
                        "org.springframework.data.repository..")
                .because("JDBC and persistence APIs are restricted to persistence packages");
        assertThrows(AssertionError.class, () -> jdbcRule.check(fixtures),
                "representative character JDBC dependency must be rejected");
    }

    @Test
    void representativeExportedCatalogContractIsPermitted() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(
                com.wowcompanion.market.LegitimateCatalogLookupConsumer.class);
        assertDoesNotThrow(() -> assertCatalogContractUseIsHonored(fixtures),
                "CatalogLookup and its nested contract types are exported");
    }

    @Test
    void synchronizationMayUseOnlyExportedPublicationContracts() {
        JavaClasses fixtures = new ClassFileImporter().importPath(
                Paths.get("target/test-classes").toAbsolutePath().toString());
        assertThrows(AssertionError.class,
                () -> assertSyncExportedContractsOnly(fixtures),
                "synchronization must reject direct dependencies on capability implementations");
        assertDoesNotThrow(
                () -> assertSyncExportedContractsOnly(classes),
                "synchronization may depend on exported application publication contracts");
    }

    private static void checkCrossPackage(String target, String... consumerPackages) {
        ArchRule rule = noClasses()
                .that().resideInAnyPackage(consumerPackages)
                .should().dependOnClassesThat()
                .resideInAPackage("com.wowcompanion." + target + ".persistence..")
                .because(target + " persistence is internal to the " + target + " capability");
        rule.check(classes);
    }

    private static void assertCatalogContractUseIsHonored(JavaClasses candidateClasses) {
        for (var javaClass : candidateClasses) {
            if (!javaClass.getName().startsWith("com.wowcompanion.market.")
                    && !javaClass.getName().startsWith("com.wowcompanion.character.")) {
                continue;
            }
            for (var dependency : javaClass.getDirectDependenciesFromSelf()) {
                String targetName = dependency.getTargetClass().getName();
                if (targetName.startsWith("com.wowcompanion.catalog.")
                        && !targetName.equals(
                                "com.wowcompanion.catalog.application.CatalogLookup")
                        && !targetName.startsWith(
                                "com.wowcompanion.catalog.application.CatalogLookup$")) {
                    throw new AssertionError(javaClass.getName()
                            + " must not depend on internal catalog class " + targetName);
                }
            }
        }
    }

    private static void assertCatalogReferenceContractsOnly(JavaClasses candidateClasses) {
        Set<String> allowed = Set.of(
                "com.wowcompanion.reference.application.ReferenceEffectiveRead",
                "com.wowcompanion.reference.application.ReferenceSubjectLookup",
                "com.wowcompanion.reference.application.CanonicalReferenceIdentity");
        for (var javaClass : candidateClasses) {
            if (!javaClass.getName().startsWith("com.wowcompanion.catalog.")) {
                continue;
            }
            for (var dependency : javaClass.getDirectDependenciesFromSelf()) {
                String targetName = dependency.getTargetClass().getName();
                if (!targetName.startsWith("com.wowcompanion.reference.")) {
                    continue;
                }
                boolean allowedContract = allowed.contains(targetName)
                        || allowed.stream().anyMatch(name -> targetName.startsWith(name + "$"));
                if (!allowedContract) {
                    throw new AssertionError(javaClass.getName()
                            + " must depend only on exported reference application contracts, not "
                            + targetName);
                }
            }
        }
    }

    private static void assertSyncExportedContractsOnly(JavaClasses candidateClasses) {
        for (var javaClass : candidateClasses) {
            if (!javaClass.getName().startsWith("com.wowcompanion.synchronization.")) {
                continue;
            }
            for (var dependency : javaClass.getDirectDependenciesFromSelf()) {
                String targetName = dependency.getTargetClass().getName();
                if (!targetName.startsWith("com.wowcompanion.catalog.")
                        && !targetName.startsWith("com.wowcompanion.market.")
                        && !targetName.startsWith("com.wowcompanion.reference.")) {
                    continue;
                }
                boolean allowed = targetName.equals(
                                "com.wowcompanion.catalog.application.CatalogPublication")
                        || targetName.startsWith(
                                "com.wowcompanion.catalog.application.CatalogPublication$")
                        || targetName.equals(
                                "com.wowcompanion.catalog.application.CatalogLookup")
                        || targetName.startsWith(
                                "com.wowcompanion.catalog.application.CatalogLookup$")
                        || targetName.equals(
                                "com.wowcompanion.catalog.application.CatalogIdentityMapping")
                        || targetName.equals(
                                "com.wowcompanion.market.application.MarketCurrentPublicationPort")
                        || targetName.startsWith(
                                "com.wowcompanion.market.application.MarketCurrentPublicationPort$")
                        || targetName.equals(
                                "com.wowcompanion.market.application.MarketHistoryPublication")
                        || targetName.startsWith(
                                "com.wowcompanion.market.application.MarketHistoryPublication$")
                        || targetName.equals(
                                "com.wowcompanion.market.application.MarketHistoryLoader")
                        || targetName.equals("com.wowcompanion.market.application.MarketScope")
                        || targetName.equals(
                                "com.wowcompanion.market.application.MarketPublicationException")
                        || targetName.equals(
                                "com.wowcompanion.reference.application.ProfessionReferencePublication")
                        || targetName.startsWith(
                                "com.wowcompanion.reference.application.ProfessionReferencePublication$");
                if (!allowed) {
                    throw new AssertionError(javaClass.getName()
                            + " must not depend on non-exported capability class " + targetName);
                }
            }
        }
    }
}
