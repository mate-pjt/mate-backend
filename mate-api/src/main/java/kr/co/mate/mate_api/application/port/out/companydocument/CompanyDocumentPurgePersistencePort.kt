package kr.co.mate.mate_api.application.port.out.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** 만료 문서 purge의 DB lease와 최종 metadata 파기를 원자적으로 소유한다. */
interface CompanyDocumentPurgePersistencePort {
    fun claimNext(command: ClaimCompanyDocumentPurgeCommand): CompanyDocumentPurgeClaim?

    fun complete(command: CompleteCompanyDocumentPurgeCommand): Boolean

    fun markFailed(command: FailCompanyDocumentPurgeCommand): Boolean
}

data class ClaimCompanyDocumentPurgeCommand(
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
) {
    init {
        require(leaseUntil.isAfter(claimedAt)) { "회사 문서 purge lease는 claim 시각 뒤에 만료되어야 합니다." }
    }
}

class CompanyDocumentPurgeClaim(
    val documentId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val leaseUntil: OffsetDateTime,
    val storageLocations: List<CompanyDocumentStorageLocation>,
) {
    init {
        require(attemptCount >= 1) { "회사 문서 purge 시도 횟수는 1 이상이어야 합니다." }
        require(storageLocations.isNotEmpty()) { "회사 문서 purge 저장 위치가 없습니다." }
        require(storageLocations.distinct().size == storageLocations.size) {
            "회사 문서 purge 저장 위치는 중복될 수 없습니다."
        }
    }

    override fun toString(): String =
        "CompanyDocumentPurgeClaim(documentId=$documentId, attemptCount=$attemptCount, " +
            "leaseOwner=$leaseOwner, leaseUntil=$leaseUntil, storageLocations=[REDACTED])"
}

data class CompleteCompanyDocumentPurgeCommand(
    val documentId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val completedAt: OffsetDateTime,
)

data class FailCompanyDocumentPurgeCommand(
    val documentId: UUID,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failedAt: OffsetDateTime,
    val retryAt: OffsetDateTime,
    val failureCode: CompanyDocumentPurgeFailureCode,
) {
    init {
        require(retryAt.isAfter(failedAt)) { "회사 문서 purge 재시도 시각은 실패 시각 뒤여야 합니다." }
    }
}

enum class CompanyDocumentPurgeFailureCode {
    STORAGE_DELETE_FAILED,
}
