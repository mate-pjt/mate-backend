package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime
import java.util.UUID

/** 정리 작업의 소유권과 완료·재시도를 원자적으로 저장한다. 요청 시각은 마이크로초로 절삭하고 실제 선행 기록을 하한으로 삼는다. */
interface CompanyMergeCleanupPersistencePort {
    /**
     * 실행 기한이 된 한 작업을 잠그고 선행 기록보다 이르지 않은 시각부터 요청한 길이의 lease를 부여한다.
     * @param command 작업자 식별자와 요청 시작 시각 및 lease 기간을 정하는 종료 시각
     * @return 소유한 작업과 저장한 lease 기한. 현재 가져올 후보가 없으면 null
     */
    fun claimNext(command: ClaimCompanyMergeCleanupCommand): CompanyMergeCleanupClaim?

    /**
     * 유효한 lease 아래 문서 삭제 완료를 확인하고 허용된 데이터와 사건을 함께 닫는다.
     * @param claim 작업을 가져올 때 반환된 소유자·시도 번호·대상 정보
     * @param completedAt 요청 완료 시각. 선행 사건과 실제 문서 purge 완료를 반영한 시각도 기존 lease 종료보다 엄격히 빨라야 한다
     * @return 완료, 문서 처리 대기 또는 lease 상실. 완료 전 조건 불충족이면 데이터를 삭제하지 않는다
     * @throws IllegalStateException 일부 완료 저장에 실패하면 전체 transaction을 rollback한다
     */
    fun complete(
        claim: CompanyMergeCleanupClaim,
        completedAt: OffsetDateTime,
    ): CompanyMergeCleanupCompletion

    /**
     * 현재 소유한 작업만 재시도 대기로 바꾸고 요청한 대기 기간을 보정된 실패 시각부터 유지한다.
     * @param command 작업·소유자·시도 번호와 요청 실패 및 다음 실행 시각
     * @return 유효한 lease의 재시도를 저장하면 true, 소유권이 없거나 만료했으면 false
     */
    fun markRetry(command: RetryCompanyMergeCleanupCommand): Boolean
}

data class ClaimCompanyMergeCleanupCommand(
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
)

data class CompanyMergeCleanupClaim(
    val jobId: Long,
    val caseId: Long,
    val sourceCompanyId: Long,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val leaseUntil: OffsetDateTime,
)

enum class CompanyMergeCleanupCompletion {
    COMPLETED,
    DOCUMENTS_PENDING,
    LOST_LEASE,
}

data class RetryCompanyMergeCleanupCommand(
    val jobId: Long,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failedAt: OffsetDateTime,
    val nextAttemptAt: OffsetDateTime,
)
