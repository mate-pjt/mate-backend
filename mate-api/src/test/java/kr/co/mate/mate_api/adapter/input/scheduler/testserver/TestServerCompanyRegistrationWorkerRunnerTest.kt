package kr.co.mate.mate_api.adapter.input.scheduler.testserver

import kr.co.mate.mate_api.adapter.input.scheduler.businessverification.BusinessRegistrationVerificationScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companydocument.CompanyDocumentOcrScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companyprofile.CompanyProfileEnrichmentStepScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companyregistration.AccountBusinessConnectionEnrichmentScheduler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.atLeast
import org.mockito.Mockito.mock
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.FileSystemResource
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TestServerCompanyRegistrationWorkerRunnerTest {
    private val ocr = mock(CompanyDocumentOcrScheduler::class.java)
    private val verification = mock(BusinessRegistrationVerificationScheduler::class.java)
    private val connectionEnrichment = mock(AccountBusinessConnectionEnrichmentScheduler::class.java)
    private val profileEnrichment = mock(CompanyProfileEnrichmentStepScheduler::class.java)

    private val runner =
        ApplicationContextRunner()
            .withBean(CompanyDocumentOcrScheduler::class.java, { ocr })
            .withBean(BusinessRegistrationVerificationScheduler::class.java, { verification })
            .withBean(AccountBusinessConnectionEnrichmentScheduler::class.java, { connectionEnrichment })
            .withBean(CompanyProfileEnrichmentStepScheduler::class.java, { profileEnrichment })
            .withUserConfiguration(TestServerCompanyRegistrationWorkerRunner::class.java)

    @Test
    fun `dev 프로필에서 설정을 켜면 회사 등록 작업 네 가지를 반복해서 부른다`() {
        runner
            .withPropertyValues("mate.runtime.company-registration-workers-enabled=true")
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { context ->
                assertThat(context.getBean(TestServerCompanyRegistrationWorkerRunner::class.java).isRunning).isTrue()
                verify(ocr, timeout(3_000).atLeast(2)).process()
                verify(verification, timeout(3_000).atLeast(2)).process()
                verify(connectionEnrichment, timeout(3_000).atLeast(2)).process()
                verify(profileEnrichment, timeout(3_000).atLeast(2)).process()
            }
    }

    @Test
    fun `application-dev 기본값으로 뜨는 Mac 개발 서버에서는 실행기를 만들지 않는다`() {
        val devDefault =
            YamlPropertySourceLoader()
                .load("application-dev", FileSystemResource("src/main/resources/application-dev.yml"))
                .single()
                .getProperty("mate.runtime.company-registration-workers-enabled")
        assertThat(devDefault).isEqualTo(false)

        runner
            .withPropertyValues("mate.runtime.company-registration-workers-enabled=$devDefault")
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { assertThat(it).doesNotHaveBean(TestServerCompanyRegistrationWorkerRunner::class.java) }
    }

    @Test
    fun `설정이 없거나 dev가 아니면 실행기를 만들지 않는다`() {
        runner
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { assertThat(it).doesNotHaveBean(TestServerCompanyRegistrationWorkerRunner::class.java) }
        for (profiles in listOf(emptyArray(), arrayOf("test"), arrayOf("prod"), arrayOf("dev", "prod"))) {
            runner
                .withPropertyValues("mate.runtime.company-registration-workers-enabled=true")
                .withInitializer { it.environment.setActiveProfiles(*profiles) }
                .run { assertThat(it).doesNotHaveBean(TestServerCompanyRegistrationWorkerRunner::class.java) }
        }
    }

    @Test
    fun `개별 스위치로 꺼진 작업은 건너뛰고 나머지만 부른다`() {
        ApplicationContextRunner()
            .withBean(CompanyDocumentOcrScheduler::class.java, { ocr })
            .withUserConfiguration(TestServerCompanyRegistrationWorkerRunner::class.java)
            .withPropertyValues("mate.runtime.company-registration-workers-enabled=true")
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .run { context ->
                assertThat(context).hasSingleBean(TestServerCompanyRegistrationWorkerRunner::class.java)
                verify(ocr, timeout(3_000).atLeast(1)).process()
            }
    }

    @Test
    fun `멈추면 더 이상 작업을 부르지 않는다`() {
        val calls = AtomicInteger()
        val firstCall = CountDownLatch(1)
        val worker =
            TestServerCompanyRegistrationWorkerRunner(
                listOf(
                    Runnable {
                        calls.incrementAndGet()
                        firstCall.countDown()
                    },
                ),
                Duration.ofMillis(10),
            )

        worker.start()
        assertThat(firstCall.await(3, TimeUnit.SECONDS)).isTrue()
        worker.stop()
        val afterStop = calls.get()
        Thread.sleep(100)

        assertThat(worker.isRunning).isFalse()
        assertThat(calls.get()).isLessThanOrEqualTo(afterStop + 1)
    }
}
