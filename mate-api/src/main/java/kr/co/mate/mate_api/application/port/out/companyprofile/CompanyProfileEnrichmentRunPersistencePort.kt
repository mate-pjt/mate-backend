package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRun
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import java.time.OffsetDateTime
import java.util.UUID

/** run과 account-scoped request ledger의 생성·집계 상태를 소유하는 persistence 경계다. */
interface CompanyProfileEnrichmentRunPersistencePort {
    /** active company row를 잠그고 존재 여부를 반환한다. */
    fun lockActiveCompany(companyId: Long): Boolean

    /** account-scoped idempotency 요청을 조회한다. */
    fun findRequest(
        accountId: Long,
        idempotencyKey: UUID,
    ): CompanyProfileEnrichmentRunRequestReadModel?

    /** run을 잠금 없이 조회한다. */
    fun findById(runId: UUID): CompanyProfileEnrichmentRun?

    /** 상태 전이를 위해 run을 row lock으로 조회한다. */
    fun findByIdForUpdate(runId: UUID): CompanyProfileEnrichmentRun?

    /** 회사의 단일 active ADMIN refresh run을 조회한다. */
    fun findActiveByCompany(companyId: Long): CompanyProfileEnrichmentRun?

    /** 새 run을 저장한다. */
    fun insert(run: CompanyProfileEnrichmentRun)

    /** 요청자를 active run에 멱등 연결하며 실제 insert 여부를 반환한다. */
    fun bindRequest(command: BindCompanyProfileEnrichmentRunRequestCommand): Boolean

    /** PENDING run을 RUNNING으로 CAS 전환한다. */
    fun markRunning(
        runId: UUID,
        startedAt: OffsetDateTime,
    ): Boolean

    /** terminal step 집계와 run 상태를 함께 갱신한다. */
    fun updateProgress(command: UpdateCompanyProfileEnrichmentRunProgressCommand)
}

/** account-scoped 요청 ledger가 가리키는 회사 run이다. */
data class CompanyProfileEnrichmentRunRequestReadModel(
    val accountId: Long,
    val idempotencyKey: UUID,
    val companyId: Long,
    val runId: UUID,
)

/** 요청 key를 같은 회사의 run에 귀속해 저장하는 값이다. */
data class BindCompanyProfileEnrichmentRunRequestCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val companyId: Long,
    val runId: UUID,
    val createdAt: OffsetDateTime,
)

/** run의 exact terminal 진행률과 lifecycle 시각을 갱신하는 값이다. */
data class UpdateCompanyProfileEnrichmentRunProgressCommand(
    val runId: UUID,
    val expectedStatuses: Set<CompanyProfileEnrichmentRunStatus>,
    val status: CompanyProfileEnrichmentRunStatus,
    val completedSteps: Int,
    val now: OffsetDateTime,
)
