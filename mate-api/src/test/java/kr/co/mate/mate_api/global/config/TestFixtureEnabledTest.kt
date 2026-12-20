package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.application.service.testfixture.TestFixtureCompanyQueryService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class TestFixtureEnabledTest {
    private val runner = ApplicationContextRunner().withUserConfiguration(TestFixtureCompanyQueryService::class.java)

    @Test
    fun `설정을 켠 prod가 아닌 서버에서만 테스트 회사 기능을 만든다`() {
        runner
            .withPropertyValues("mate.test-fixtures.enabled=true")
            .run { assertThat(it).hasSingleBean(TestFixtureCompanyQueryService::class.java) }
    }

    @Test
    fun `설정이 없으면 테스트 회사 기능을 만들지 않는다`() {
        runner.run { assertThat(it).doesNotHaveBean(TestFixtureCompanyQueryService::class.java) }
    }

    @Test
    fun `prod 프로필이면 설정을 켜도 테스트 회사 기능을 만들지 않는다`() {
        runner
            .withPropertyValues("mate.test-fixtures.enabled=true")
            .withInitializer { it.environment.setActiveProfiles("prod") }
            .run { assertThat(it).doesNotHaveBean(TestFixtureCompanyQueryService::class.java) }
    }
}
