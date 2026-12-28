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
 *   shared  &lt;-  audit  &lt;-  consent
 *   shared  &lt;-  audit  &lt;-  devices
 *   shared  &lt;-  audit  &lt;-  { consent, devices }  &lt;-  biometrics  &lt;-  analysis   (analysis also uses consent)
 * </pre>
 * An arrow means "may depend on the one it points to". Nothing may point the other way. The wellness modules
 * (consent, devices, biometrics, analysis) know nothing of organisations, users or sign-in, and those know nothing of them.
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
                        "com.stressguard.audit..", "com.stressguard.orgs..", "com.stressguard.users..", "com.stressguard.auth..",
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void auditOnlyKnowsShared() {
        noClasses().that().resideInAPackage("com.stressguard.audit..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.stressguard.orgs..", "com.stressguard.users..", "com.stressguard.auth..",
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void orgsDoNotKnowUsersOrAuthOrTheWellnessModules() {
        noClasses().that().resideInAPackage("com.stressguard.orgs..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.users..", "com.stressguard.auth..",
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void usersDoNotKnowAuthOrTheWellnessModules() {
        noClasses().that().resideInAPackage("com.stressguard.users..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.auth..",
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void authDoesNotKnowTheWellnessModules() {
        noClasses().that().resideInAPackage("com.stressguard.auth..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void consentAndDevicesKnowNeitherEachOtherNorTheRestOfTheApplication() {
        noClasses().that().resideInAPackage("com.stressguard.consent..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.auth..", "com.stressguard.devices..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
        noClasses().that().resideInAPackage("com.stressguard.devices..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.auth..", "com.stressguard.consent..", "com.stressguard.biometrics..", "com.stressguard.analysis..", "com.stressguard.checkin..", "com.stressguard.account..")
                .check(production);
    }

    @Test
    void biometricsOnlyKnowSharedAuditConsentAndDevices() {
        noClasses().that().resideInAPackage("com.stressguard.biometrics..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.auth..", "com.stressguard.analysis..", "com.stressguard.account..")
                .check(production);
    }

    /** The check-in is a small module of its own: it may know the shared code, the audit log and the consent module, and nothing else. */
    @Test
    void checkinOnlyKnowsSharedAuditAndConsent() {
        noClasses().that().resideInAPackage("com.stressguard.checkin..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.auth..", "com.stressguard.devices..", "com.stressguard.biometrics..",
                        "com.stressguard.analysis..", "com.stressguard.account..")
                .check(production);
    }

    /** The analysis sends a person's summaries to another service: it may read them only through the biometrics module and may know nothing else. */
    @Test
    void analysisOnlyKnowsSharedAuditConsentAndBiometrics() {
        noClasses().that().resideInAPackage("com.stressguard.analysis..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.auth..", "com.stressguard.devices..", "com.stressguard.account..")
                .check(production);
    }

    /**
     * The account module erases and exports a person's data through one database function and plain SQL. It may know
     * the shared code, the audit log and the auth module (for the password check) and none of the others, so it can
     * never read or change data through another module's code.
     */
    @Test
    void accountOnlyKnowsSharedAuditAndAuth() {
        noClasses().that().resideInAPackage("com.stressguard.account..")
                .should().dependOnClassesThat().resideInAnyPackage("com.stressguard.orgs..", "com.stressguard.users..",
                        "com.stressguard.consent..", "com.stressguard.devices..", "com.stressguard.biometrics..",
                        "com.stressguard.analysis..", "com.stressguard.checkin..")
                .check(production);
    }

    /** Only the analysis module may talk to the AI engine: no other class opens an HTTP connection with the engine's key. */
    @Test
    void onlyTheAnalysisModuleUsesTheEngineSettings() {
        noClasses().that().resideOutsideOfPackages("com.stressguard.analysis..", "com.stressguard.shared.config..")
                .should().dependOnClassesThat().haveFullyQualifiedName("com.stressguard.shared.config.StressGuardProperties$AiEngine")
                .check(production);
    }

    /**
     * The background-job identity opens extra paths through the database policies (V5). Whoever can create it can read
     * every person's raw summaries, so only the retention code may, and nobody can add a second user of it by accident.
     */
    @Test
    void onlyTheRetentionCodeMayCreateTheBackgroundJobContext() {
        noClasses().that().doNotHaveFullyQualifiedName("com.stressguard.biometrics.RetentionService")
                .and().doNotHaveFullyQualifiedName("com.stressguard.shared.tenant.TenantContext")
                .should().callMethod(com.stressguard.shared.tenant.TenantContext.class, "systemJob", String.class)
                .check(production);
    }

    /** The platform scope is Super-Admin-only. The one door to it is PlatformAccess (plus the start-up code). */
    @Test
    void onlyPlatformAccessAndStartUpMayCreateThePlatformContext() {
        noClasses().that().doNotHaveFullyQualifiedName("com.stressguard.shared.security.PlatformAccess")
                .and().doNotHaveFullyQualifiedName("com.stressguard.auth.PlatformBootstrap")
                .and().doNotHaveFullyQualifiedName("com.stressguard.shared.tenant.TenantContext")
                .should().callMethod(com.stressguard.shared.tenant.TenantContext.class, "platform", java.util.UUID.class)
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
                .should().resideInAnyPackage("com.stressguard.audit", "com.stressguard.orgs", "com.stressguard.users", "com.stressguard.auth",
                        "com.stressguard.consent", "com.stressguard.devices", "com.stressguard.biometrics", "com.stressguard.analysis",
                        "com.stressguard.account", "com.stressguard.checkin")
                .check(production);
    }
}
