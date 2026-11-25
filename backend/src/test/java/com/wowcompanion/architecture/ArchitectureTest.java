package com.wowcompanion.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchitectureTest {
    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter().importPath(
                Paths.get("target/classes").toAbsolutePath().toString());
    }

    @Test
    void controllerClassesDoNotAccessPersistence() {
        assertTrue(classes.stream().anyMatch(javaClass ->
                javaClass.getName().endsWith("CatalogController")
                        || javaClass.getName().endsWith("MarketController")
                        || javaClass.getName().endsWith("CharacterController")
                        || javaClass.getName().endsWith("ReferenceController")
                        || javaClass.getName().endsWith("SyncController")));

        ArchRule rule = noClasses()
                .that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat()
                .resideInAPackage("..persistence..")
                .because("REST controllers must delegate persistence work to application services");
        rule.check(classes);

        ArchRule jdbcRule = noClasses()
                .that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate")
                .because("REST controllers must not execute JDBC");
        jdbcRule.check(classes);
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
                .haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate")
                .because("only capability persistence implementations may execute JdbcTemplate");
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
                        "com.wowcompanion.reference..",
                        "com.wowcompanion.synchronization..")
                .because("catalog must not depend on other capabilities");
        catalogRule.check(classes);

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

        ArchRule marketInternalRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.market..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.catalog.persistence..",
                        "com.wowcompanion.catalog.domain..",
                        "com.wowcompanion.character..",
                        "com.wowcompanion.reference..",
                        "com.wowcompanion.synchronization..")
                .because("market may communicate with catalog only through CatalogLookup");
        marketInternalRule.check(classes);

        ArchRule characterInternalRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.character..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.catalog.persistence..",
                        "com.wowcompanion.catalog.domain..",
                        "com.wowcompanion.market..",
                        "com.wowcompanion.reference..",
                        "com.wowcompanion.synchronization..")
                .because("character may communicate with catalog only through CatalogLookup");
        characterInternalRule.check(classes);

        ArchRule referenceInternalRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.reference..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.catalog..",
                        "com.wowcompanion.market..",
                        "com.wowcompanion.character..",
                        "com.wowcompanion.synchronization..")
                .because("reference must not access internal classes of other capabilities");
        referenceInternalRule.check(classes);

        ArchRule syncInternalRule = noClasses()
                .that().resideInAPackage("com.wowcompanion.synchronization..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.wowcompanion.catalog..",
                        "com.wowcompanion.market..",
                        "com.wowcompanion.character..",
                        "com.wowcompanion.reference..")
                .because("synchronization must not access internal classes of other capabilities");
        syncInternalRule.check(classes);
    }

    @Test
    void monolithicApiControllerIsRemoved() {
        assertTrue(classes.stream().noneMatch(javaClass ->
                javaClass.getName().endsWith("CompanionApiController")));
    }

    private static void checkCrossPackage(String target, String... consumerPackages) {
        ArchRule rule = noClasses()
                .that().resideInAnyPackage(consumerPackages)
                .should().dependOnClassesThat()
                .resideInAPackage("com.wowcompanion." + target + ".persistence..")
                .because(target + " persistence is internal to the " + target + " capability");
        rule.check(classes);
    }
}
