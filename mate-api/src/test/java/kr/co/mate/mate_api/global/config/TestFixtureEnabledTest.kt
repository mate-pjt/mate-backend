package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.application.service.testfixture.TestFixtureCompanyQueryService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class TestFixtureEnabledTest {
    private val runner = ApplicationContextRunner().withUserConfiguration(TestFixtureCompanyQueryService::class.java)

    @Test
    fun `dev 프로필에서 설정을 켰을 때만 테스트 회사 기능을 만든다`() {
        runner
            .withPropertyValues("mate.test-fixtures.enabled=true")
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { assertThat(it).hasSingleBean(TestFixtureCompanyQueryService::class.java) }
    }

    @Test
    fun `dev 프로필이어도 설정이 없으면 테스트 회사 기능을 만들지 않는다`() {
        runner
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { assertThat(it).doesNotHaveBean(TestFixtureCompanyQueryService::class.java) }
    }

    @Test
    fun `dev가 아니거나 prod가 함께 켜지면 설정을 켜도 테스트 회사 기능을 만들지 않는다`() {
        for (profiles in listOf(emptyArray(), arrayOf("test"), arrayOf("prod"), arrayOf("dev", "prod"))) {
            runner
                .withPropertyValues("mate.test-fixtures.enabled=true")
                .withInitializer { it.environment.setActiveProfiles(*profiles) }
                .run { assertThat(it).doesNotHaveBean(TestFixtureCompanyQueryService::class.java) }
        }
    }
}
