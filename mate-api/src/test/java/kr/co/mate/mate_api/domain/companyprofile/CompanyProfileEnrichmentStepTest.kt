package kr.co.mate.mate_api.domain.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileEnrichmentStepTest {
    @Test
    fun `step 상태와 type은 승인된 계약과 terminal 여부를 제공한다`() {
        assertThat(CompanyProfileEnrichmentStepStatus.entries)
            .containsExactly(
                CompanyProfileEnrichmentStepStatus.PENDING,
                CompanyProfileEnrichmentStepStatus.PROCESSING,
                CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                CompanyProfileEnrichmentStepStatus.SUCCESS,
                CompanyProfileEnrichmentStepStatus.NO_DATA,
                CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                CompanyProfileEnrichmentStepStatus.CANCELLED,
            )
        assertThat(CompanyProfileEnrichmentStepStatus.entries.filter { it.terminal })
            .containsExactly(
                CompanyProfileEnrichmentStepStatus.SUCCESS,
                CompanyProfileEnrichmentStepStatus.NO_DATA,
                CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                CompanyProfileEnrichmentStepStatus.CANCELLED,
            )
        assertThat(CompanyProfileEnrichmentStepType.entries)
            .containsExactly(
                CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
            )
    }

    @Test
    fun `pending processing transient failure lifecycle은 attempt lease retry 조합을 강제한다`() {
        val pending = step()
        val processing =
            step(
                status = CompanyProfileEnrichmentStepStatus.PROCESSING,
                attemptCount = 1,
                nextAttemptAt = null,
                leaseOwner = LEASE_OWNER,
                leaseUntil = STARTED_AT.plusMinutes(1),
                lastAttemptStartedAt = STARTED_AT,
                updatedAt = STARTED_AT,
            )
        val transientFailure =
            step(
                status = CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                attemptCount = 2,
                nextAttemptAt = FAILED_AT.plusSeconds(10),
                lastAttemptStartedAt = STARTED_AT,
                lastFailureCategory = "UPSTREAM_UNAVAILABLE",
                updatedAt = FAILED_AT,
            )

        assertThat(pending.attemptCount).isZero()
        assertThat(processing.leaseOwner).isEqualTo(LEASE_OWNER)
        assertThat(transientFailure.nextAttemptAt).isEqualTo(FAILED_AT.plusSeconds(10))

        assertThatThrownBy {
            step(
                status = CompanyProfileEnrichmentStepStatus.PROCESSING,
                attemptCount = 1,
                nextAttemptAt = null,
                leaseOwner = LEASE_OWNER,
                leaseUntil = null,
                lastAttemptStartedAt = STARTED_AT,
                updatedAt = STARTED_AT,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            step(
                status = CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                attemptCount = 2,
                nextAttemptAt = FAILED_AT.plusSeconds(9),
                lastAttemptStartedAt = STARTED_AT,
                lastFailureCategory = "UPSTREAM_UNAVAILABLE",
                updatedAt = FAILED_AT,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `terminal lifecycle은 성공과 실패의 failure category 및 완료 시각을 구분한다`() {
        val success = terminalStep(CompanyProfileEnrichmentStepStatus.SUCCESS, null)
        val noData = terminalStep(CompanyProfileEnrichmentStepStatus.NO_DATA, null)
        val mismatch = terminalStep(CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH, "IDENTITY_MISMATCH")
        val permanentFailure = terminalStep(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE, "SCHEMA_ERROR")
        val cancelled =
            step(
                status = CompanyProfileEnrichmentStepStatus.CANCELLED,
                attemptCount = 0,
                nextAttemptAt = null,
                completedAt = COMPLETED_AT,
                updatedAt = COMPLETED_AT,
            )

        assertThat(listOf(success, noData, mismatch, permanentFailure, cancelled).map { it.status.terminal })
            .containsOnly(true)
        assertThat(mismatch.lastFailureCategory).isEqualTo("IDENTITY_MISMATCH")

        assertThatThrownBy {
            terminalStep(CompanyProfileEnrichmentStepStatus.SUCCESS, "UNEXPECTED_FAILURE")
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            terminalStep(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE, null)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            terminalStep(CompanyProfileEnrichmentStepStatus.NO_DATA, null, completedAt = COMPLETED_AT.plusSeconds(1))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun terminalStep(
        status: CompanyProfileEnrichmentStepStatus,
        failureCategory: String?,
        completedAt: OffsetDateTime = COMPLETED_AT,
    ) = step(
        status = status,
        attemptCount = 1,
        nextAttemptAt = null,
        lastAttemptStartedAt = STARTED_AT,
        lastFailureCategory = failureCategory,
        completedAt = completedAt,
        updatedAt = COMPLETED_AT,
    )

    private fun step(
        status: CompanyProfileEnrichmentStepStatus = CompanyProfileEnrichmentStepStatus.PENDING,
        attemptCount: Int = 0,
        nextAttemptAt: OffsetDateTime? = CREATED_AT,
        leaseOwner: UUID? = null,
        leaseUntil: OffsetDateTime? = null,
        lastAttemptStartedAt: OffsetDateTime? = null,
        lastFailureCategory: String? = null,
        completedAt: OffsetDateTime? = null,
        updatedAt: OffsetDateTime = CREATED_AT,
    ) = CompanyProfileEnrichmentStep(
        id = UUID.randomUUID(),
        runId = UUID.randomUUID(),
        type = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
        status = status,
        attemptCount = attemptCount,
        nextAttemptAt = nextAttemptAt,
        leaseOwner = leaseOwner,
        leaseUntil = leaseUntil,
        lastAttemptStartedAt = lastAttemptStartedAt,
        lastFailureCategory = lastFailureCategory,
        completedAt = completedAt,
        createdAt = CREATED_AT,
        updatedAt = updatedAt,
    )

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")
        val STARTED_AT: OffsetDateTime = CREATED_AT.plusSeconds(1)
        val FAILED_AT: OffsetDateTime = STARTED_AT.plusSeconds(1)
        val COMPLETED_AT: OffsetDateTime = FAILED_AT.plusSeconds(1)
        val LEASE_OWNER: UUID = UUID.randomUUID()
    }
}
