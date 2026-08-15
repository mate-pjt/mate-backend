package kr.co.mate.mate_api.domain.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class CompanyProfileEnrichmentPolicyTest {
    @Test
    fun `기본 run은 세 step과 총 네 번 실행 및 5 10 15초 재시도를 사용한다`() {
        assertThat(CompanyProfileEnrichmentPolicy.TOTAL_STEPS).isEqualTo(3)
        assertThat(CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS).isEqualTo(4)
        assertThat(CompanyProfileEnrichmentPolicy.nextAttemptAt(1, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(5))
        assertThat(CompanyProfileEnrichmentPolicy.nextAttemptAt(2, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(10))
        assertThat(CompanyProfileEnrichmentPolicy.nextAttemptAt(3, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(15))
        assertThat(CompanyProfileEnrichmentPolicy.nextAttemptAt(4, FAILED_AT)).isNull()
        assertThatThrownBy { CompanyProfileEnrichmentPolicy.nextAttemptAt(0, FAILED_AT) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `completedSteps는 세 step 중 terminal 상태만 집계한다`() {
        assertThat(
            CompanyProfileEnrichmentPolicy.completedSteps(
                listOf(
                    CompanyProfileEnrichmentStepStatus.SUCCESS,
                    CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                    CompanyProfileEnrichmentStepStatus.CANCELLED,
                ),
            ),
        ).isEqualTo(2)
        assertThatThrownBy {
            CompanyProfileEnrichmentPolicy.completedSteps(listOf(CompanyProfileEnrichmentStepStatus.SUCCESS))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `기본 run은 세 step type을 중복과 누락 없이 가져야 한다`() {
        CompanyProfileEnrichmentPolicy.requireCompleteStepSet(CompanyProfileEnrichmentStepType.entries)

        assertThatThrownBy {
            CompanyProfileEnrichmentPolicy.requireCompleteStepSet(
                listOf(
                    CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                    CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                    CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `run 집계는 terminal 세 개만 COMPLETED이고 취소는 완료 진행률과 별도로 우선한다`() {
        assertThat(
            CompanyProfileEnrichmentPolicy.aggregateRunStatus(
                listOf(
                    CompanyProfileEnrichmentStepStatus.SUCCESS,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                ),
            ),
        ).isEqualTo(CompanyProfileEnrichmentRunStatus.COMPLETED)
        assertThat(
            CompanyProfileEnrichmentPolicy.aggregateRunStatus(
                listOf(
                    CompanyProfileEnrichmentStepStatus.SUCCESS,
                    CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                    CompanyProfileEnrichmentStepStatus.PENDING,
                ),
            ),
        ).isEqualTo(CompanyProfileEnrichmentRunStatus.RUNNING)
        assertThat(
            CompanyProfileEnrichmentPolicy.aggregateRunStatus(
                List(3) { CompanyProfileEnrichmentStepStatus.CANCELLED },
                cancelled = true,
            ),
        ).isEqualTo(CompanyProfileEnrichmentRunStatus.CANCELLED)
    }

    private companion object {
        val FAILED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
    }
}
