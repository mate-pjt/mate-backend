package kr.co.mate.mate_api.domain.companyprofile.projection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class CompanyProfileReportProjectionJobPolicyTest {
    @Test
    fun `page 재시도도 5 10 15초 뒤 총 네 번만 실행한다`() {
        assertThat(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(1, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(5))
        assertThat(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(2, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(10))
        assertThat(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(3, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(15))
        assertThat(CompanyProfileReportProjectionJobPolicy.nextAttemptAt(4, FAILED_AT)).isNull()
    }

    @Test
    fun `upper bound 완료는 회사 실패가 하나라도 있으면 partial이다`() {
        assertThat(CompanyProfileReportProjectionJobPolicy.terminalStatus(0))
            .isEqualTo(CompanyProfileReportProjectionJobStatus.COMPLETED)
        assertThat(CompanyProfileReportProjectionJobPolicy.terminalStatus(1))
            .isEqualTo(CompanyProfileReportProjectionJobStatus.PARTIALLY_COMPLETED)
    }

    private companion object {
        val FAILED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
    }
}
