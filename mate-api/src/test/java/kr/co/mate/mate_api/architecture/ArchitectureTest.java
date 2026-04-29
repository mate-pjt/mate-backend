package kr.co.mate.mate_api.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import lombok.Data;
import lombok.Setter;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "kr.co.mate.mate_api", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureTest {

    // 1. Layered Architecture
    @ArchTest
    static final ArchRule controllers_should_not_depend_on_repositories =
            noClasses()
                    .that().resideInAPackage("..controller..")
                    .should().dependOnClassesThat().resideInAPackage("..repository..")
                    .allowEmptyShould(true)
                    .because("Controller는 Service만 의존해야 합니다. (헌법 제2장)");

    @ArchTest
    static final ArchRule controllers_should_not_depend_on_entities =
            noClasses()
                    .that().resideInAPackage("..controller..")
                    .should().dependOnClassesThat().areAnnotatedWith(Entity.class)
                    .allowEmptyShould(true)
                    .because("Controller는 Entity를 직접 다루지 않고 DTO를 사용해야 합니다. (헌법 제2장)");

    @ArchTest
    static final ArchRule repositories_should_not_depend_on_services_or_controllers =
            noClasses()
                    .that().resideInAPackage("..repository..")
                    .should().dependOnClassesThat().resideInAnyPackage("..service..", "..controller..")
                    .allowEmptyShould(true)
                    .because("Repository는 어떤 상위 계층에도 의존해서는 안 됩니다. (헌법 제2장)");

    // 2. Entity Constraints
    @ArchTest
    static final ArchRule entities_should_not_have_setters =
            noClasses()
                    .that().areAnnotatedWith(Entity.class)
                    .should().beAnnotatedWith("lombok.Setter")
                    .orShould().beAnnotatedWith("lombok.Data")
                    .allowEmptyShould(true)
                    .because("Entity에는 @Setter나 @Data를 절대 사용할 수 없습니다. (헌법 제3장)");

    @ArchTest
    static final ArchRule entities_should_not_depend_on_dtos =
            noClasses()
                    .that().areAnnotatedWith(Entity.class)
                    .should().dependOnClassesThat().resideInAPackage("..dto..")
                    .allowEmptyShould(true)
                    .because("Entity는 DTO에 의존해서는 안 됩니다. 변환은 Service나 DTO 내에서 수행해야 합니다. (헌법 제2장)");

    @ArchTest
    static final ArchRule no_one_to_many_in_entities =
            fields()
                    .that().areDeclaredInClassesThat().areAnnotatedWith(Entity.class)
                    .should().notBeAnnotatedWith(OneToMany.class)
                    .allowEmptyShould(true)
                    .because("컬렉션 조회가 필요하면 자식 Repository에서 findBy로 해결해야 하며, @OneToMany는 금지됩니다. (헌법 제3장)");

    // 3. Naming Conventions
    @ArchTest
    static final ArchRule controllers_should_be_suffixed_with_controller =
            classes()
                    .that().resideInAPackage("..controller..")
                    .and().areAnnotatedWith(RestController.class)
                    .should().haveSimpleNameEndingWith("Controller")
                    .allowEmptyShould(true)
                    .because("컨트롤러 클래스는 이름이 Controller로 끝나야 합니다.");
}
