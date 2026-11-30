package com.delta.admin.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "com.delta", importOptions = ImportOption.DoNotIncludeTests.class)
class ControllerPersistenceBoundaryTest {
    @ArchTest
    static final ArchRule noControllerTransactions = noClasses().that().haveSimpleNameEndingWith("Controller")
            .should().dependOnClassesThat().haveFullyQualifiedName(Transactional.class.getName());

    @ArchTest
    static final ArchRule noControllerJdbc = noClasses().that().haveSimpleNameEndingWith("Controller")
            .should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class);
}
