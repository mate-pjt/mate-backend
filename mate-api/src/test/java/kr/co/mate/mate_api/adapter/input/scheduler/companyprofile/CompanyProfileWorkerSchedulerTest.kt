package kr.co.mate.mate_api.adapter.input.scheduler.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.ProcessCompanyProfileEnrichmentStepUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ProcessCompanyProfileReportProjectionPageUseCase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test

class CompanyProfileWorkerSchedulerTest {
    @Test
    fun `enrichment scheduler는 tick마다 use case를 한 번 위임한다`() {
        var calls = 0
        val scheduler =
            CompanyProfileEnrichmentStepScheduler(
                ProcessCompanyProfileEnrichmentStepUseCase {
                    calls++
                    true
                },
            )

        scheduler.process()

        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `enrichment scheduler는 use case 예외를 tick 밖으로 전파하지 않는다`() {
        val scheduler =
            CompanyProfileEnrichmentStepScheduler(
                ProcessCompanyProfileEnrichmentStepUseCase { throw IllegalStateException("safe synthetic failure") },
            )

        assertThatCode(scheduler::process).doesNotThrowAnyException()
    }

    @Test
    fun `report projection scheduler는 tick마다 use case를 한 번 위임한다`() {
        var calls = 0
        val scheduler =
            CompanyProfileReportProjectionScheduler(
                ProcessCompanyProfileReportProjectionPageUseCase {
                    calls++
                    true
                },
            )

        scheduler.process()

        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `report projection scheduler는 use case 예외를 tick 밖으로 전파하지 않는다`() {
        val scheduler =
            CompanyProfileReportProjectionScheduler(
                ProcessCompanyProfileReportProjectionPageUseCase { throw IllegalStateException("safe synthetic failure") },
            )

        assertThatCode(scheduler::process).doesNotThrowAnyException()
    }
}
