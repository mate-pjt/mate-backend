package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 사용자 polling과 선택된 version의 수동 OCR 재시도에 필요한 권한 제한 persistence 경계다. */
interface CompanyDocumentProcessingPersistencePort {
    /**
     * 교체 후보가 있으면 후보를, 없으면 현재 판본을 조회한다.
     * @param command 조회 계정과 접근 범위를 확인할 문서
     * @return 허용된 판본의 처리 정보. 개인 문서에만 검증 당시 나라장터 번호를 포함하며 접근할 수 없으면 null이다.
     */
    fun findCurrentProcessing(command: FindCompanyDocumentProcessingCommand): CompanyDocumentProcessingSnapshot?

    /**
     * 계정이 등록을 시작했지만 아직 회사에 연결하지 않은 서류의 처리 정보를 찾는다. 삭제한 서류는 제외한다.
     * @param ownerAccountId 서류를 올린 계정. 다른 계정의 서류는 찾지 않는다.
     * @return [findCurrentProcessing]과 같은 판본의 처리 정보. 계정마다 하나만 있을 수 있고 없으면 null이다.
     */
    fun findInProgressProcessing(ownerAccountId: Long): CompanyDocumentProcessingSnapshot?

    /** 권한 있는 OCR_FAILED 선택 version에 새 generation을 멱등하게 만들고 OCR_PENDING으로 되돌린다. */
    fun requestManualRetry(command: RequestCompanyDocumentOcrRetryPersistenceCommand): CompanyDocumentOcrRetryOutcome
}

data class FindCompanyDocumentProcessingCommand(
    val accountId: Long,
    val documentId: UUID,
)

data class RequestCompanyDocumentOcrRetryPersistenceCommand(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
    val idempotencyKey: UUID,
    val jobId: UUID,
    val requestedAt: OffsetDateTime,
)

/** 외부 저장 식별자와 OCR 원문 없이 선택된 version 상태와 허용된 증명서 필드만 담는다. */
class CompanyDocumentProcessingSnapshot(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val documentType: CompanyDocumentType,
    val status: CompanyDocumentVersionStatus,
    val failureCode: String?,
    val retryExpiresAt: OffsetDateTime?,
    val proposalId: UUID?,
    val updatedAt: OffsetDateTime,
    val extractedFields: BusinessRegistrationExtractedFields?,
    val filename: String? = null,
    val contentType: String? = null,
    val sizeBytes: Long? = null,
    val pageCount: Int? = null,
    val uploaderAccountId: Long? = null,
    val uploaderDisplayName: String? = null,
    val uploadedAt: OffsetDateTime? = null,
    val modifiedAt: OffsetDateTime? = null,
    val validFrom: LocalDate? = null,
    val validUntil: LocalDate? = null,
    val current: Boolean = true,
    val canViewOriginal: Boolean = true,
    val proposedTelephoneNumber: String? = null,
    /** 표시 판본과 무관하게 이 서류의 판본 중 하나가 현재 회사 인증 근거이면 참이다. */
    val verificationEvidence: Boolean = false,
) {
    override fun toString(): String =
        "CompanyDocumentProcessingSnapshot(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, documentType=$documentType, status=$status, " +
            "failureCode=$failureCode, retryExpiresAt=$retryExpiresAt, proposalId=$proposalId, " +
            "updatedAt=$updatedAt, metadata=[REDACTED], fields=[REDACTED])"
}

/** OCR_SUCCEEDED version에서만 소유자에게 노출하는 사업자등록증 필수값이다. */
class BusinessRegistrationExtractedFields(
    val businessNumber: String,
    val companyName: String,
    val representativeName: String,
    val openingDate: String,
    val businessAddress: String,
) {
    override fun toString(): String = "BusinessRegistrationExtractedFields(values=[REDACTED])"
}

sealed interface CompanyDocumentOcrRetryOutcome {
    data class Accepted(
        val snapshot: CompanyDocumentProcessingSnapshot,
        val replayed: Boolean,
    ) : CompanyDocumentOcrRetryOutcome

    data object NotFound : CompanyDocumentOcrRetryOutcome

    data object InvalidState : CompanyDocumentOcrRetryOutcome

    data object Expired : CompanyDocumentOcrRetryOutcome

    data object IdempotencyConflict : CompanyDocumentOcrRetryOutcome
}
