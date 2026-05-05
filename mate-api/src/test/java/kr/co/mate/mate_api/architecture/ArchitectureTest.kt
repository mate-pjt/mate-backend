package kr.co.mate.mate_api.architecture

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import jakarta.persistence.Entity
import jakarta.persistence.OneToMany
import org.springframework.web.bind.annotation.RestController

@AnalyzeClasses(packages = ["kr.co.mate.mate_api"], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {
    @ArchTest
    @JvmField
    val controllersShouldNotDependOnRepositories: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..controller..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..repository..")
            .allowEmptyShould(true)
            .because("Controller는 Service만 의존해야 합니다. (헌법 제2장)")

    @ArchTest
    @JvmField
    val controllersShouldNotDependOnEntities: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..controller..")
            .should()
            .dependOnClassesThat()
            .areAnnotatedWith(Entity::class.java)
            .allowEmptyShould(true)
            .because("Controller는 Entity를 직접 다루지 않고 DTO를 사용해야 합니다. (헌법 제2장)")

    @ArchTest
    @JvmField
    val repositoriesShouldNotDependOnServicesOrControllers: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..repository..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..service..", "..controller..")
            .allowEmptyShould(true)
            .because("Repository는 어떤 상위 계층에도 의존해서는 안 됩니다. (헌법 제2장)")

    @ArchTest
    @JvmField
    val entitiesShouldNotHaveSetters: ArchRule =
        noClasses()
            .that()
            .areAnnotatedWith(Entity::class.java)
            .should()
            .beAnnotatedWith("lombok.Setter")
            .orShould()
            .beAnnotatedWith("lombok.Data")
            .allowEmptyShould(true)
            .because("Entity에는 @Setter나 @Data를 절대 사용할 수 없습니다. (헌법 제3장)")

    @ArchTest
    @JvmField
    val entitiesShouldNotDependOnDtos: ArchRule =
        noClasses()
            .that()
            .areAnnotatedWith(Entity::class.java)
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..dto..")
            .allowEmptyShould(true)
            .because("Entity는 DTO에 의존해서는 안 됩니다. 변환은 Service나 DTO 내에서 수행해야 합니다. (헌법 제2장)")

    @ArchTest
    @JvmField
    val noOneToManyInEntities: ArchRule =
        fields()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith(Entity::class.java)
            .should()
            .notBeAnnotatedWith(OneToMany::class.java)
            .allowEmptyShould(true)
            .because("컬렉션 조회가 필요하면 자식 Repository에서 findBy로 해결해야 하며, @OneToMany는 금지됩니다. (헌법 제3장)")

    @ArchTest
    @JvmField
    val controllersShouldBeSuffixedWithController: ArchRule =
        classes()
            .that()
            .resideInAPackage("..controller..")
            .and()
            .areAnnotatedWith(RestController::class.java)
            .should()
            .haveSimpleNameEndingWith("Controller")
            .allowEmptyShould(true)
            .because("컨트롤러 클래스는 이름이 Controller로 끝나야 합니다.")
}
