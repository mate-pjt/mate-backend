package kr.co.mate.mate_api.adapter.input.web.companydocument.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import java.util.UUID

/** 기존 사업자등록증을 교체할 새 version의 기준 version과 upload metadata다. */
data class CreateCompanyDocumentVersionRequest(
    val replacesVersionId: UUID,
    @field:NotBlank
    @field:Size(max = 255)
    val originalFilename: String,
    @field:NotBlank
    val contentType: String,
    val sizeBytes: Long,
    @field:NotBlank
    val sha256: String,
) {
    fun toUpload(): CompanyDocumentUpload =
        CompanyDocumentUpload.of(
            CompanyDocumentType.BUSINESS_REGISTRATION.name,
            originalFilename,
            contentType,
            sizeBytes,
            sha256,
        )

    override fun toString(): String =
        "CreateCompanyDocumentVersionRequest(replacesVersionId=$replacesVersionId, " +
            "contentType=$contentType, sizeBytes=$sizeBytes, metadata=[REDACTED])"
}
