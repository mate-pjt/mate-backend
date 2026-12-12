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
        verificationEvidence,
    )

fun RetryCompanyDocumentOcrResult.toResponse(): RetryCompanyDocumentOcrResponse =
    RetryCompanyDocumentOcrResponse(documentId, versionId, versionNumber, status.name)

fun RetryBusinessRegistrationVerificationResult.toResponse(): RetryBusinessRegistrationVerificationResponse =
    RetryBusinessRegistrationVerificationResponse(documentId, versionId, status.name)
