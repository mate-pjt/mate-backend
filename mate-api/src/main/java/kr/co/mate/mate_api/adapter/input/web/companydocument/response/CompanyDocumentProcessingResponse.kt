package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentProcessingResult
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrResult
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationResult
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 비공개 object 위치 없이 권한에 맞는 후보 우선 처리 상태만 반환한다. */
class CompanyDocumentProcessingResponse(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val documentType: String,
    val status: String,
    val failureCode: String?,
    val canRetry: Boolean,
    val retryExpiresAt: OffsetDateTime?,
    val proposalId: UUID?,
    val updatedAt: OffsetDateTime,
    val extractedFields: BusinessRegistrationFieldsResponse?,
    val filename: String?,
    val contentType: String?,
    val sizeBytes: Long?,
    val pageCount: Int?,
    val uploaderAccountId: Long?,
    val uploaderDisplayName: String?,
    val uploadedAt: OffsetDateTime?,
    val modifiedAt: OffsetDateTime?,
    val validFrom: LocalDate?,
    val validUntil: LocalDate?,
    val current: Boolean,
    @field:Schema(description = "본인 서류 검증 때 나라장터에서 받은 전화번호. 회사 확인 단계가 아니거나 번호가 없으면 비어 있습니다.")
    val proposedTelephoneNumber: String?,
    /** 표시 판본과 무관하게 이 서류의 판본 중 하나가 현재 회사 인증 근거이면 참이다. */
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val verificationEvidence: Boolean = false,
) {
    override fun toString(): String =
        "CompanyDocumentProcessingResponse(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, documentType=$documentType, status=$status, failureCode=$failureCode, " +
            "canRetry=$canRetry, retryExpiresAt=$retryExpiresAt, proposalId=$proposalId, " +
            "updatedAt=$updatedAt, metadata=[REDACTED], fields=[REDACTED])"
}

class BusinessRegistrationFieldsResponse(
    val businessNumber: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val companyName: String,
    val representativeName: String,
    val openingDate: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val businessAddress: String,
) {
    override fun toString(): String = "BusinessRegistrationFieldsResponse(values=[REDACTED])"
}

data class RetryCompanyDocumentOcrResponse(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: String,
)

data class RetryBusinessRegistrationVerificationResponse(
    val documentId: UUID,
    val versionId: UUID,
    val status: String,
)

/**
 * @receiver 조회자의 원본 열람 범위가 적용된 서류 처리 결과
 * @return 판독값과 나라장터에서 받은 전화번호를 구분한 문서 상태 응답
 */
fun CompanyDocumentProcessingResult.toResponse(): CompanyDocumentProcessingResponse =
    CompanyDocumentProcessingResponse(
        documentId,
        versionId,
        versionNumber,
        documentType.name,
        status.name,
        failureCode,
        canRetry,
        retryExpiresAt,
        proposalId,
        updatedAt,
        extractedFields?.let {
            BusinessRegistrationFieldsResponse(
                it.businessNumber,
                it.companyName,
                it.representativeName,
                it.openingDate,
                it.businessAddress,
            )
        },
        filename,
        contentType,
        sizeBytes,
        pageCount,
        uploaderAccountId,
        uploaderDisplayName,
        uploadedAt,
        modifiedAt,
        validFrom,
        validUntil,
        current,
        proposedTelephoneNumber,
        verificationEvidence,
    )

fun RetryCompanyDocumentOcrResult.toResponse(): RetryCompanyDocumentOcrResponse =
    RetryCompanyDocumentOcrResponse(documentId, versionId, versionNumber, status.name)

fun RetryBusinessRegistrationVerificationResult.toResponse(): RetryBusinessRegistrationVerificationResponse =
    RetryBusinessRegistrationVerificationResponse(documentId, versionId, status.name)
