package com.b2b.orders.processor.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** El dominio no conoce Spring, Kafka, MongoDB, HTTP, Jackson ni logging (enunciado §7 y §12). */
@AnalyzeClasses(packages = "com.b2b.orders.processor", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String[] FRAMEWORKS = {
        "org.springframework..", "org.apache.kafka..", "com.mongodb..", "org.bson..", "com.fasterxml..", "java.net..",
        "java.net.http..", "jakarta..", "io.micrometer.."
    };

    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(FRAMEWORKS)
            .because("la lógica de negocio debe poder probarse y evolucionar sin infraestructura");

    @ArchTest
    static final ArchRule domainDoesNotLog = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.slf4j..")
            .because("el dominio devuelve decisiones; quien orquesta decide qué registrar");

    @ArchTest
    static final ArchRule domainDoesNotDependOnOuterLayers = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("..application..", "..infrastructure..");
}
