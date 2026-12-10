package io.github.rock.yichen.pay.app;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * 架构约束：把 AGENTS.md 中的模块依赖方向与分层规则固化为测试，避免规则只停留在文档。
 */
@AnalyzeClasses(packages = "io.github.rock.yichen.pay", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule core_should_not_depend_on_frameworks = noClasses()
            .that()
            .resideInAPackage("io.github.rock.yichen.pay.core..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..", "jakarta.persistence..", "com.fasterxml.jackson..");

    @ArchTest
    static final ArchRule core_should_not_depend_on_outer_layers = noClasses()
            .that()
            .resideInAPackage("io.github.rock.yichen.pay.core..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "io.github.rock.yichen.pay.ledger..",
                    "io.github.rock.yichen.pay.app..",
                    "io.github.rock.yichen.pay.adapter..",
                    "io.github.rock.yichen.pay.sdk..");

    @ArchTest
    static final ArchRule ledger_should_not_depend_on_application = noClasses()
            .that()
            .resideInAPackage("io.github.rock.yichen.pay.ledger..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "io.github.rock.yichen.pay.app..",
                    "io.github.rock.yichen.pay.adapter..",
                    "io.github.rock.yichen.pay.sdk..");

    @ArchTest
    static final ArchRule stripe_adapter_should_not_depend_on_application = noClasses()
            .that()
            .resideInAPackage("io.github.rock.yichen.pay.adapter.stripe..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("io.github.rock.yichen.pay.app..", "io.github.rock.yichen.pay.sdk..");

    @ArchTest
    static final ArchRule api_layer_should_not_access_persistence_directly = noClasses()
            .that()
            .resideInAnyPackage("io.github.rock.yichen.pay.app.api..", "io.github.rock.yichen.pay.app.console..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("io.github.rock.yichen.pay.app.infrastructure.persistence..");

    @ArchTest
    static final ArchRule application_services_should_not_depend_on_controllers = noClasses()
            .that()
            .resideInAnyPackage(
                    "io.github.rock.yichen.pay.app.reconciliation..",
                    "io.github.rock.yichen.pay.app.infrastructure..",
                    "io.github.rock.yichen.pay.app.gateway..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("io.github.rock.yichen.pay.app.api..", "io.github.rock.yichen.pay.app.console..");
}
