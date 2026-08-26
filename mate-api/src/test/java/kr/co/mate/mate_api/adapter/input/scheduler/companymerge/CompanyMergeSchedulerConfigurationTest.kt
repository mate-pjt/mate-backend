package kr.co.mate.mate_api.adapter.input.scheduler.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeExpiryUseCase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class CompanyMergeSchedulerConfigurationTest {
    private val contextRunner =
        ApplicationContextRunner()
            .withBean(ProcessCompanyMergeExpiryUseCase::class.java, { mock(ProcessCompanyMergeExpiryUseCase::class.java) })
            .withBean(ProcessCompanyMergeCleanupUseCase::class.java, { mock(ProcessCompanyMergeCleanupUseCase::class.java) })
            .withUserConfiguration(CompanyMergeExpiryScheduler::class.java, CompanyMergeCleanupScheduler::class.java)

    @Test
    fun `scheduler는 기본 활성이고 test 설정처럼 false면 생성하지 않는다`() {
        contextRunner.run { context ->
            assertThat(context).hasSingleBean(CompanyMergeExpiryScheduler::class.java)
            assertThat(context).hasSingleBean(CompanyMergeCleanupScheduler::class.java)
        }
        contextRunner
            .withPropertyValues(
                "mate.company-merge.expiry.scheduler-enabled=false",
                "mate.company-merge.cleanup.scheduler-enabled=false",
            ).run { context ->
                assertThat(context).doesNotHaveBean(CompanyMergeExpiryScheduler::class.java)
                assertThat(context).doesNotHaveBean(CompanyMergeCleanupScheduler::class.java)
            }
    }

    @Test
    fun `scheduler는 use case에 한 번 위임하고 한 건 실패가 다음 주기 실행을 깨뜨리지 않는다`() {
        val expiry = mock(ProcessCompanyMergeExpiryUseCase::class.java)
        val cleanup = mock(ProcessCompanyMergeCleanupUseCase::class.java)
        CompanyMergeExpiryScheduler(expiry).process()
        CompanyMergeCleanupScheduler(cleanup).process()
        verify(expiry).processNext()
        verify(cleanup).processNext()

        doThrow(IllegalStateException("expiry failure")).`when`(expiry).processNext()
        doThrow(IllegalStateException("cleanup failure")).`when`(cleanup).processNext()
        assertThatCode { CompanyMergeExpiryScheduler(expiry).process() }.doesNotThrowAnyException()
        assertThatCode { CompanyMergeCleanupScheduler(cleanup).process() }.doesNotThrowAnyException()
    }
}
