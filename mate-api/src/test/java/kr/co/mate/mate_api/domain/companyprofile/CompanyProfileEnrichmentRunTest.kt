package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileEnrichmentRunTest {
    @Test
    fun `run 상태와 trigger는 승인된 계약만 제공한다`() {
        assertThat(CompanyProfileEnrichmentRunStatus.entries)
            .containsExactly(
                CompanyProfileEnrichmentRunStatus.PENDING,
                CompanyProfileEnrichmentRunStatus.RUNNING,
                CompanyProfileEnrichmentRunStatus.COMPLETED,
                CompanyProfileEnrichmentRunStatus.CANCELLED,
            )
        assertThat(CompanyProfileEnrichmentTriggerType.entries)
            .containsExactly(
                CompanyProfileEnrichmentTriggerType.SIGNUP,
                CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            )
    }

    @Test
    fun `signup은 connection만 refresh는 company만 대상으로 허용한다`() {
        val signup = run(trigger = CompanyProfileEnrichmentTriggerType.SIGNUP, connectionId = CONNECTION_ID)
        val refresh = run(trigger = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, connectionId = null, companyId = 1L)

        assertThat(signup.accountBusinessConnectionId).isEqualTo(CONNECTION_ID)
        assertThat(signup.companyId).isNull()
        assertThat(refresh.accountBusinessConnectionId).isNull()
        assertThat(refresh.companyId).isEqualTo(1L)
        assertThat(refresh.businessNumber).isEqualTo(BUSINESS_NUMBER)

        assertThatThrownBy {
            run(trigger = CompanyProfileEnrichmentTriggerType.SIGNUP, connectionId = null)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            run(trigger = CompanyProfileEnrichmentTriggerType.SIGNUP, connectionId = CONNECTION_ID, companyId = 1L)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            run(trigger = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, connectionId = CONNECTION_ID, companyId = 1L)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `run lifecycle은 terminal step 집계와 시작 완료 시각을 상태별로 제한한다`() {
        val pending = run()
        val running =
            run(
                status = CompanyProfileEnrichmentRunStatus.RUNNING,
                completedSteps = 2,
                startedAt = STARTED_AT,
                updatedAt = STARTED_AT,
            )
        val completed =
            run(
                status = CompanyProfileEnrichmentRunStatus.COMPLETED,
                completedSteps = 3,
                startedAt = STARTED_AT,
                completedAt = COMPLETED_AT,
                updatedAt = COMPLETED_AT,
            )
        val cancelled =
            run(
                status = CompanyProfileEnrichmentRunStatus.CANCELLED,
                completedSteps = 3,
                completedAt = COMPLETED_AT,
                updatedAt = COMPLETED_AT,
            )

        assertThat(pending.completedSteps).isZero()
        assertThat(running.completedSteps).isEqualTo(2)
        assertThat(completed.completedAt).isEqualTo(COMPLETED_AT)
        assertThat(cancelled.startedAt).isNull()

        assertThatThrownBy {
            run(status = CompanyProfileEnrichmentRunStatus.RUNNING, completedSteps = 3, startedAt = STARTED_AT, updatedAt = STARTED_AT)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            run(
                status = CompanyProfileEnrichmentRunStatus.COMPLETED,
                completedSteps = 2,
                startedAt = STARTED_AT,
                completedAt = COMPLETED_AT,
                updatedAt = COMPLETED_AT,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { run(totalSteps = 4) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun run(
        trigger: CompanyProfileEnrichmentTriggerType = CompanyProfileEnrichmentTriggerType.SIGNUP,
        connectionId: UUID? = CONNECTION_ID,
        companyId: Long? = null,
        status: CompanyProfileEnrichmentRunStatus = CompanyProfileEnrichmentRunStatus.PENDING,
        totalSteps: Int = CompanyProfileEnrichmentPolicy.TOTAL_STEPS,
        completedSteps: Int = 0,
        startedAt: OffsetDateTime? = null,
        completedAt: OffsetDateTime? = null,
        updatedAt: OffsetDateTime = CREATED_AT,
    ) = CompanyProfileEnrichmentRun(
        id = UUID.randomUUID(),
        accountBusinessConnectionId = connectionId,
        companyId = companyId,
        businessNumber = BUSINESS_NUMBER,
        requestedByAccountId = 1L,
        triggerType = trigger,
        status = status,
        totalSteps = totalSteps,
        completedSteps = completedSteps,
        startedAt = startedAt,
        completedAt = completedAt,
        createdAt = CREATED_AT,
        updatedAt = updatedAt,
    )

    private companion object {
        val CONNECTION_ID: UUID = UUID.randomUUID()
        val BUSINESS_NUMBER = BusinessNumber("1234500001")
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val STARTED_AT: OffsetDateTime = CREATED_AT.plusSeconds(1)
        val COMPLETED_AT: OffsetDateTime = STARTED_AT.plusSeconds(1)
    }
}
