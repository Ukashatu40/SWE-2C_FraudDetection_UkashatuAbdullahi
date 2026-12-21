package com.shieldpay.fraud.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Ports and adapters (ADR-012). Dependencies point inwards: adapters know the application, never the reverse.
 *
 * <pre>
 *   adapter.in  ->  application  <-  adapter.out
 *                        |
 *                   core modules
 * </pre>
 */
public final class HexagonalRules {

    private static final String[] TECHNOLOGY = {"io.grpc..", "io.opentelemetry..", "com.shieldpay.fraud.observe..", "io.envoyproxy..", "io.lettuce..", "io.micrometer..", "org.springframework..", "org.apache.kafka..", "org.neo4j..", "java.sql..", "javax.sql..", "com.zaxxer..", "ai.onnxruntime..", "io.github.resilience4j..", "com.shieldpay.fraud.grpc..", "com.shieldpay.fraud.client.."};

    private HexagonalRules() {}

    /** Checks one service, given its root package. */
    public static void checkService(String root) {
        JavaClasses service = production(root);
        noClasses().that().resideInAPackage(root + ".application..").should().dependOnClassesThat().resideInAnyPackage(TECHNOLOGY)
                .because("a use case must be testable without a server, a database or a framework").check(service);
        noClasses().that().resideInAPackage(root + ".application..").should().dependOnClassesThat().resideInAPackage(root + ".adapter..")
                .because("the application owns its ports and the adapters implement them").check(service);
        noClasses().that().resideInAPackage(root + ".adapter.in..").should().dependOnClassesThat().resideInAPackage(root + ".adapter.out..")
                .because("adapters meet only through the application").check(service);
        noClasses().that().resideInAPackage(root + ".adapter.out..").should().dependOnClassesThat().resideInAPackage(root + ".adapter.in..")
                .because("adapters meet only through the application").check(service);
        classes().that().resideInAPackage(root + "..").should().resideInAnyPackage(root, root + ".application..", root + ".adapter.in..", root + ".adapter.out..")
                .because("the root package only wires the service together").check(service);
    }

    /** Checks a core module: plain Java, no technology, no package cycles. */
    public static void checkCore(String root) {
        JavaClasses core = production(root);
        noClasses().should().dependOnClassesThat().resideInAnyPackage(TECHNOLOGY).because("core logic outlives frameworks").check(core);
        slices().matching(root + ".(*)..").should().beFreeOfCycles().allowEmptyShould(true).check(core);
    }

    private static JavaClasses production(String root) {
        return new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(root);
    }
}
