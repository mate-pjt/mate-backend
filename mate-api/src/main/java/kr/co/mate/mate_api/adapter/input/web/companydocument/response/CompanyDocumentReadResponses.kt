package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentAccessTicketResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentVersionResult
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

data class CompanyDocumentVersionResponse(
    val versionId: UUID,
    val filename: String,
    val contentType: String,
    val sizeBytes: Long,
    val pageCount: Int?,
    val versionNumber: Int,
    val uploaderAccountId: Long,
    val uploaderDisplayName: String?,
    val uploadedAt: OffsetDateTime,
    val modifiedAt: OffsetDateTime,
    val validFrom: LocalDate?,
    val validUntil: LocalDate?,
    val status: String,
    val failureCode: String?,
    val current: Boolean,
)

class CompanyDocumentAccessTicketResponse(
    val url: String,
    val expiresAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyDocumentAccessTicketResponse([REDACTED])"
}

fun CompanyDocumentVersionResult.toResponse() =
    CompanyDocumentVersionResponse(
        versionId,
        filename,
        contentType,
        sizeBytes,
        pageCount,
        versionNumber,
        uploaderAccountId,
        uploaderDisplayName,
        uploadedAt,
        modifiedAt,
        validFrom,
        validUntil,
        status.name,
        failureCode,
        current,
    )

fun CompanyDocumentAccessTicketResult.toResponse() = CompanyDocumentAccessTicketResponse(url, expiresAt)
