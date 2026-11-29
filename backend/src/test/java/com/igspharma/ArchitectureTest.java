package com.igspharma;

import com.igspharma.audit.AuditService;
import com.igspharma.common.persistence.TenantAuditedEntity;
import com.igspharma.common.persistence.TenantScoped;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

/**
 * Règles d'architecture vérifiées à chaque build (fitness functions). Une règle cassée signale une
 * dérive : corriger le code plutôt que la règle, ou documenter l'exception ici.
 */
@AnalyzeClasses(packages = "com.igspharma", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /**
     * Contrôleurs qui lisent encore un repository directement (lectures simples, dette assumée) :
     * aucun nouveau contrôleur ne doit s'y ajouter.
     */
    static final Set<String> CONTROLLERS_WITH_REPOSITORIES = Set.of(
            "com.igspharma.audit.AuditController",
            "com.igspharma.console.ConsolePlatformController",
            "com.igspharma.notification.NotificationController",
            "com.igspharma.iam.auth.AuthController",
            "com.igspharma.platform.SettingsController",
            "com.igspharma.pos.web.PublicReceiptController");

    /**
     * Entités qui portent tenant_id elles-mêmes : globales ou à tenant facultatif (audit, médias,
     * jetons, file d'emails, imports plateforme) ou dont tenant_id est la clé.
     */
    static final Set<String> ENTITIES_WITH_OWN_TENANT_ID = Set.of(
            "com.igspharma.audit.AuditEntry", "com.igspharma.device.DeviceEnrollment",
            "com.igspharma.iam.RefreshToken", "com.igspharma.importexport.ImportJob", "com.igspharma.media.Media",
            "com.igspharma.notification.EmailMessage", "com.igspharma.platform.branding.TenantBranding",
            "com.igspharma.platform.currency.TenantDenomination");

    private static DescribedPredicate<JavaClass> named(Set<String> names) {
        return DescribedPredicate.describe("listés en exception", c -> names.contains(c.getName()));
    }

    @ArchTest
    static final ArchRule controllersDoNotUseRepositories = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .and(DescribedPredicate.not(named(CONTROLLERS_WITH_REPOSITORIES)))
            .should().dependOnClassesThat().areAssignableTo(Repository.class)
            .because("les contrôleurs passent par un service (transactions, contexte pharmacie, audit)");

    @ArchTest
    static final ArchRule tenantEntitiesInheritTenantScope = fields()
            .that().haveName("tenantId")
            .and().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
            .and().areDeclaredInClassesThat(DescribedPredicate.not(named(ENTITIES_WITH_OWN_TENANT_ID)))
            .should(new ArchCondition<>("être hérité de TenantScoped ou TenantAuditedEntity") {
                @Override
                public void check(com.tngtech.archunit.core.domain.JavaField field, ConditionEvents events) {
                    events.add(SimpleConditionEvent.violated(field, field.getOwner().getName()
                            + " déclare tenantId : hériter de TenantScoped / TenantAuditedEntity"));
                }
            })
            .allowEmptyShould(true)
            .because("l'affectation automatique du tenant (@PrePersist) et la RLS reposent sur la classe de base");

    @ArchTest
    static final ArchRule tenantBaseClassesStayInCommon = classes()
            .that().areAssignableTo(TenantScoped.class).or().areAssignableTo(TenantAuditedEntity.class)
            .should().beAnnotatedWith(Entity.class)
            .orShould().haveSimpleName("TenantScoped")
            .orShould().haveSimpleName("TenantAuditedEntity");

    @ArchTest
    static final ArchRule readOnlyTransactionsDoNotAudit = methods()
            .that().areAnnotatedWith(Transactional.class)
            .should(new ArchCondition<>("ne pas écrire dans le journal d'audit si readOnly = true") {
                @Override
                public void check(JavaMethod method, ConditionEvents events) {
                    Transactional tx = method.getAnnotationOfType(Transactional.class);
                    if (!tx.readOnly()) {
                        return;
                    }
                    method.getMethodCallsFromSelf().stream()
                            .filter(call -> call.getTargetOwner().isEquivalentTo(AuditService.class)
                                    && call.getName().equals("record"))
                            .forEach(call -> events.add(SimpleConditionEvent.violated(method,
                                    method.getFullName() + " (readOnly) appelle AuditService.record")));
                }
            })
            .because("une transaction en lecture seule ne peut pas insérer l'entrée d'audit");

    @ArchTest
    static final ArchRule noFieldInjection = fields()
            .should().notBeAnnotatedWith(Autowired.class)
            .because("injection par constructeur (testable, champs final)");

    @ArchTest
    static final ArchRule commonIsIndependent = noClasses()
            .that().resideInAPackage("com.igspharma.common..")
            .should().dependOnClassesThat().resideInAnyPackage("com.igspharma.catalog..", "com.igspharma.stock..",
                    "com.igspharma.pos..", "com.igspharma.purchasing..", "com.igspharma.finance..",
                    "com.igspharma.inventory..", "com.igspharma.iam..", "com.igspharma.platform..",
                    "com.igspharma.reference..", "com.igspharma.dashboard..", "com.igspharma.documents..",
                    "com.igspharma.importexport..", "com.igspharma.console..", "com.igspharma.demo..")
            .because("le socle technique ne dépend d'aucun module métier");

    @ArchTest
    static final ArchRule demoDataIsNotUsedByBusinessCode = noClasses()
            .that().resideOutsideOfPackage("com.igspharma.demo..")
            .should().dependOnClassesThat().resideInAPackage("com.igspharma.demo..");

    @ArchTest
    static final ArchRule noStandardStreams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule noJavaUtilLogging = NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static void importsTheWholeApplication(JavaClasses classes) {
        org.assertj.core.api.Assertions.assertThat(classes.size()).isGreaterThan(200);
    }
}
