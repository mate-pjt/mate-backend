package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

fun interface GetCompanyDocumentProcessingUseCase {
    /**
     * 조회할 수 있는 서류의 처리 단계와 회사 확인 정보를 제공한다.
     * @param command 로그인한 계정과 처리 상태를 확인할 문서
     * @return 판본별 처리 상태. 본인의 개인 문서로 회사 확인을 기다릴 때만 현재 판본의 나라장터 전화번호를 포함한다.
     * 문서가 없거나 열람할 수 없으면 미존재 오류로 처리하고 필수 판독값이 빠지면 판본 충돌로 처리한다.
     */
    fun get(command: GetCompanyDocumentProcessingCommand): CompanyDocumentProcessingResult
}

/** 창을 닫거나 기기를 바꿔 서류 ID를 잃은 계정이 등록을 이어 가게 한다. */
fun interface GetInProgressCompanyDocumentUseCase {
    /**
     * 계정이 올렸지만 아직 회사에 연결하지 않은 사업자등록증을 찾는다.
     * 이 서류가 있으면 새 등록이 거절되므로, 호출자는 이 결과로 이어서 처리하거나 교체·삭제한다.
     * @param accountId 로그인한 계정. 다른 계정의 서류는 돌려주지 않는다.
     * @return [GetCompanyDocumentProcessingUseCase]와 같은 처리 상태. 진행 중인 서류가 없으면 null이다.
     * 판독값이 빠진 과거 기록도 서류를 찾아 교체·삭제할 수 있게 오류 대신 판독값만 비워 돌려준다.
     */
    fun getInProgress(accountId: Long): CompanyDocumentProcessingResult?
}

fun interface RetryCompanyDocumentOcrUseCase {
    fun retry(command: RetryCompanyDocumentOcrCommand): RetryCompanyDocumentOcrResult
}

data class GetCompanyDocumentProcessingCommand(
    val accountId: Long,
    val documentId: UUID,
)

data class RetryCompanyDocumentOcrCommand(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
    val idempotencyKey: UUID,
)

/** 사용자에게 공개할 현재 처리 상태이며 storage·checksum·OCR confidence는 포함하지 않는다. */
class CompanyDocumentProcessingResult(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val documentType: CompanyDocumentType,
    val status: CompanyDocumentVersionStatus,
    val failureCode: String?,
    val canRetry: Boolean,
    val retryExpiresAt: OffsetDateTime?,
    val proposalId: UUID?,
    val updatedAt: OffsetDateTime,
    val extractedFields: BusinessRegistrationFieldsResult?,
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
    val proposedTelephoneNumber: String? = null,
    /** 표시 판본과 무관하게 이 서류의 판본 중 하나가 현재 회사 인증 근거이면 참이다. */
    val verificationEvidence: Boolean = false,
) {
    override fun toString(): String =
        "CompanyDocumentProcessingResult(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, documentType=$documentType, status=$status, failureCode=$failureCode, " +
            "canRetry=$canRetry, retryExpiresAt=$retryExpiresAt, proposalId=$proposalId, " +
            "updatedAt=$updatedAt, metadata=[REDACTED], fields=[REDACTED])"
}

class BusinessRegistrationFieldsResult(
    val businessNumber: String,
    val companyName: String,
    val representativeName: String,
    val openingDate: String,
    val businessAddress: String,
) {
    override fun toString(): String = "BusinessRegistrationFieldsResult(values=[REDACTED])"
}

data class RetryCompanyDocumentOcrResult(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
)
