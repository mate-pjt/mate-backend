package kr.co.mate.mate_api.architecture

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.freeze.FreezingArchRule

@AnalyzeClasses(packages = ["kr.co.mate.mate_api"], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {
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
    val applicationServicesShouldNotDependOnAdaptersOrGeneratedJooqTypes: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..application.service..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..adapter.input..", "..adapter.out.nara.dto..", "..generated.jooq..")
            .allowEmptyShould(true)
            .because("Application Service는 input/output port에 의존하고 adapter 구현체나 DB generated 타입에 의존하지 않습니다.")

    @ArchTest
    @JvmField
    val inboundAdaptersShouldNotDependOnOutboundDetails: ArchRule =
        FreezingArchRule.freeze(
            noClasses()
                .that()
                .resideInAPackage("..adapter.input..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..adapter.out..", "..application.port.out..", "..generated.jooq..")
                .allowEmptyShould(true)
                .because(
                    "input adapter는 input port만 호출해요. 저장·조회는 application service가 output port로 하고, " +
                        "adapter.out 타입은 port의 command/result로 바꿔 받아요.",
                ),
        )

    @ArchTest
    @JvmField
    val inboundAdaptersShouldNotDependOnApplicationServices: ArchRule =
        FreezingArchRule.freeze(
            noClasses()
                .that()
                .resideInAPackage("..adapter.input..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("..application.service..")
                .allowEmptyShould(true)
                .because("service 패키지의 타입을 port(command/result)나 domain으로 옮기고, adapter는 port만 의존해요. scheduler·cli도 input port를 호출해요."),
        )

    @ArchTest
    @JvmField
    val outboundAdaptersShouldNotDependOnApplicationServices: ArchRule =
        FreezingArchRule.freeze(
            noClasses()
                .that()
                .resideInAPackage("..adapter.out..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("..application.service..")
                .allowEmptyShould(true)
                .because("service 패키지의 타입을 port(command/result)나 domain으로 옮기고, adapter는 port만 의존해요."),
        )

    @ArchTest
    @JvmField
    val portsShouldNotDependOnApplicationServices: ArchRule =
        FreezingArchRule.freeze(
            noClasses()
                .that()
                .resideInAPackage("..application.port..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage("..application.service..")
                .allowEmptyShould(true)
                .because("port가 service 타입을 쓰면 방향이 거꾸로예요. 그 타입을 port(command/result)나 domain으로 옮겨요."),
        )

    @ArchTest
    @JvmField
    val naraAdapterDtosShouldNotLeakIntoApplicationDomainOrInboundAdapters: ArchRule =
        noClasses()
            .that()
            .resideInAnyPackage("..application..", "..domain..", "..adapter.input..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..adapter.out.nara.dto..")
            .allowEmptyShould(true)
            .because("나라장터 HTTP 응답 DTO는 outbound Nara adapter 내부에서 port model로 변환되어야 합니다.")

    @ArchTest
    @JvmField
    val generatedJooqTypesShouldStayOutOfApplicationInputAdaptersAndDomain: ArchRule =
        noClasses()
            .that()
            .resideInAnyPackage("..application..", "..adapter.input..", "..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..generated.jooq..")
            .allowEmptyShould(true)
            .because("jOOQ generated 타입은 hexagonal 구조의 persistence adapter 내부 구현으로 격리합니다.")

    @ArchTest
    @JvmField
    val bidInputPortRootPackageShouldNotContainClassesDirectly: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("kr.co.mate.mate_api.application.port.input.bid")
            .should()
            .bePublic()
            .allowEmptyShould(true)
            .because("bid input port 루트에는 class를 직접 두지 않고 notice/bidnoticelist 하위 책임 패키지에 둡니다.")

    @ArchTest
    @JvmField
    val bidOutputPortRootPackageShouldNotContainClassesDirectly: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("kr.co.mate.mate_api.application.port.out.bid")
            .should()
            .bePublic()
            .allowEmptyShould(true)
            .because("bid output port 루트에는 class를 직접 두지 않고 notice/bidnoticelist 하위 책임 패키지에 둡니다.")

    @ArchTest
    @JvmField
    val noticeInputPortsShouldNotDependOnBidNoticeListSourcePayloadInputPorts: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..application.port.input.bid.notice..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..application.port.input.bid.bidnoticelist..")
            .allowEmptyShould(true)
            .because("notice input port는 bid notice list source payload input port 계약과 독립적으로 유지합니다.")

    @ArchTest
    @JvmField
    val noticeOutputPortsShouldNotDependOnBidNoticeListSourcePayloadOutputPorts: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..application.port.out.bid.notice..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..application.port.out.bid.bidnoticelist..")
            .allowEmptyShould(true)
            .because("정규화 공고 저장 output port는 bid notice list source payload 처리 output port와 독립적으로 유지합니다.")

    @ArchTest
    @JvmField
    val bidNoticeListSourcePayloadOutputPortsShouldNotDependOnNoticeOutputPorts: ArchRule =
        noClasses()
            .that()
            .resideInAPackage("..application.port.out.bid.bidnoticelist..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..application.port.out.bid.notice..")
            .allowEmptyShould(true)
            .because("bid notice list source payload output port는 notice 저장 output port 계약을 직접 품지 않습니다.")

    @ArchTest
    @JvmField
    val outputPortCommandTypesShouldResideInCommandPackages: ArchRule =
        classes()
            .that()
            .resideInAPackage("..application.port.out.bid..")
            .and()
            .haveSimpleNameEndingWith("Command")
            .should()
            .resideInAPackage("..command..")
            .allowEmptyShould(true)
            .because("output port command 타입은 command 하위 패키지에 둡니다.")

    @ArchTest
    @JvmField
    val outputPortResultTypesShouldResideInResultPackages: ArchRule =
        classes()
            .that()
            .resideInAPackage("..application.port.out.bid..")
            .and()
            .haveSimpleNameEndingWith("Result")
            .should()
            .resideInAPackage("..result..")
            .allowEmptyShould(true)
            .because("output port result 타입은 result 하위 패키지에 둡니다.")

    @ArchTest
    @JvmField
    val outputPortKeyTypesShouldResideInModelPackages: ArchRule =
        classes()
            .that()
            .resideInAPackage("..application.port.out.bid..")
            .and()
            .haveSimpleNameEndingWith("Key")
            .should()
            .resideInAPackage("..model..")
            .allowEmptyShould(true)
            .because("output port 식별 모델 타입은 model 하위 패키지에 둡니다.")
}
