package kr.co.mate.mate_api.architecture

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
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
    val controllersShouldNotDependOnDomainModels: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..controller..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..domain..entity..")
            .allowEmptyShould(true)
            .because("Controller는 도메인 모델을 직접 다루지 않고 DTO를 사용해야 합니다. (헌법 제2장)")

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
    val domainModelsShouldNotDependOnDtos: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..domain..entity..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..dto..")
            .allowEmptyShould(true)
            .because("도메인 모델은 API DTO에 의존해서는 안 됩니다. (헌법 제2장)")

    @ArchTest
    @JvmField
    val productionCodeShouldNotDependOnJpaOrHibernate: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("kr.co.mate.mate_api..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("jakarta.persistence..", "org.hibernate..", "org.springframework.data.jpa..")
            .allowEmptyShould(true)
            .because("영속성은 Flyway와 jOOQ를 사용하며 JPA/Hibernate에 의존하지 않습니다.")

    @ArchTest
    @JvmField
    val generatedJooqTypesShouldStayOutOfUpperAndDomainLayers: ArchRule =
        noClasses()
            .that()
            .resideInAnyPackage("..controller..", "..service..", "..dto..", "..usecase..", "..entity..", "..vo..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..generated.jooq..")
            .allowEmptyShould(true)
            .because("jOOQ generated 타입은 repository 구현 내부에서만 사용해야 합니다.")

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
