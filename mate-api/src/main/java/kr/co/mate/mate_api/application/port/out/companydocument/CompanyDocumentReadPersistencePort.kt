package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

interface CompanyDocumentReadPersistencePort {
    fun findAuthorizedVersions(
        accountId: Long,
        documentId: UUID,
    ): List<CompanyDocumentVersionReadSnapshot>?

    fun findAuthorizedAccessVersion(
        accountId: Long,
        documentId: UUID,
        versionId: UUID,
    ): CompanyDocumentAccessSnapshot?
}

data class CompanyDocumentVersionReadSnapshot(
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

class CompanyDocumentAccessSnapshot(
    val status: CompanyDocumentVersionStatus,
    val filename: String,
    val contentType: String,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String = "CompanyDocumentAccessSnapshot(status=$status, contentType=$contentType, storageIdentity=[REDACTED])"
}
