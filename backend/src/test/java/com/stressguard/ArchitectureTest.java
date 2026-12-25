package com.stressguard;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The module boundaries of the modular monolith, enforced by the build. A pull request that breaks one of
 * these rules fails here instead of being discovered months later.
 *
 * <pre>
 *   shared  &lt;-  audit  &lt;-  orgs  &lt;-  users  &lt;-  auth
 * </pre>
 * An arrow means "may depend on the one it points to". Nothing may point the other way.
 */
class ArchitectureTest {

    private static JavaClasses production;

    @BeforeAll
    static void importClasses() {
        production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.stressguard");
    }

    @Test
    void modulesHaveNoCycles() {
        slices().matching("com.stressguard.(*)..").should().beFreeOfCycles().check(production);
    }

    @Test
    void sharedKnowsNoOtherModule() {
        noClasses().that().resideInAPackage("com.stressguard.shared..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.stressguard.audit..", "com.stressguard.orgs..", "com.stressguard.users..", "com.stressguard.auth..")
                .check(production);
    }

    @Test
    void auditOnlyKnowsShared() {
        noClasses().that().resideInAPackage("com.stressguard.audit..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.stressguard.orgs..", "com.stressguard.users..", "com.stressguard.auth..")
                .check(production);
    }

    @Test
    void orgsDoNotKnowUsersOrAuth() {
        noClasses().that().resideInAPackage("com.stressguard.orgs..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.users..", "com.stressguard.auth..")
                .check(production);
    }

    @Test
    void usersDoNotKnowAuth() {
        noClasses().that().resideInAPackage("com.stressguard.users..")
                .should().dependOnClassesThat().resideInAPackage("com.stressguard.auth..")
                .check(production);
    }

    @Test
    void controllersGoThroughServicesNeverStraightToRepositories() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .check(production);
    }

    @Test
    void controllersNeverExposeDatabaseEntities() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().areAnnotatedWith(jakarta.persistence.Entity.class)
                .check(production);
    }

    @Test
    void nothingPrintsToTheConsoleInsteadOfLogging() {
        ArchRule rule = com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
        rule.check(production);
    }

    @Test
    void everyRestControllerIsInsideAFeatureModule() {
        classes().that().areAnnotatedWith(org.springframework.web.bind.annotation.RestController.class)
                .should().resideInAnyPackage("com.stressguard.audit", "com.stressguard.orgs", "com.stressguard.users", "com.stressguard.auth")
                .check(production);
    }
}
