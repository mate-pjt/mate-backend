package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

fun interface GetCompanyDocumentVersionsUseCase {
    fun get(command: GetCompanyDocumentVersionsCommand): List<CompanyDocumentVersionResult>
}

fun interface IssueCompanyDocumentAccessTicketUseCase {
    fun issue(command: IssueCompanyDocumentAccessTicketCommand): CompanyDocumentAccessTicketResult
}

data class GetCompanyDocumentVersionsCommand(
    val accountId: Long,
    val documentId: UUID,
)

data class IssueCompanyDocumentAccessTicketCommand(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
    val purpose: CompanyDocumentAccessPurpose,
)

data class CompanyDocumentVersionResult(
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
    val status: CompanyDocumentVersionStatus,
    val failureCode: String?,
    val current: Boolean,
)

class CompanyDocumentAccessTicketResult(
    val url: String,
    val expiresAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyDocumentAccessTicketResult([REDACTED])"
}
