package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentAccessTicketResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentVersionResult
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketCommand
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentVersionReadSnapshot
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

@Service
class CompanyDocumentReadService(
    private val persistencePort: CompanyDocumentReadPersistencePort,
    private val storagePort: CompanyDocumentAccessStoragePort,
) : GetCompanyDocumentVersionsUseCase,
    IssueCompanyDocumentAccessTicketUseCase {
    override fun get(command: GetCompanyDocumentVersionsCommand): List<CompanyDocumentVersionResult> =
        persistencePort
            .findAuthorizedVersions(command.accountId, command.documentId)
            ?.map { it.toResult() }
            ?: throw MateException(CompanyDocumentErrorCode.NOT_FOUND)

    override fun issue(command: IssueCompanyDocumentAccessTicketCommand): CompanyDocumentAccessTicketResult {
        val snapshot =
            persistencePort.findAuthorizedAccessVersion(command.accountId, command.documentId, command.versionId)
                ?: throw MateException(CompanyDocumentErrorCode.NOT_FOUND)
        if (snapshot.status !in ACCESSIBLE_STATUSES) throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        val ticket =
            storagePort.createUserAccessTicket(
                CompanyDocumentUserAccessPresignCommand(
                    snapshot.storageLocation,
                    snapshot.storageVersionId,
                    snapshot.contentType,
                    snapshot.filename,
                    command.purpose,
                    CompanyDocumentUploadPolicy.USER_DOWNLOAD_DURATION,
                ),
            )
        return CompanyDocumentAccessTicketResult(ticket.url, ticket.expiresAt)
    }

    private companion object {
        val ACCESSIBLE_STATUSES =
            setOf(
                CompanyDocumentVersionStatus.OCR_SUCCEEDED,
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                CompanyDocumentVersionStatus.VERIFIED,
                CompanyDocumentVersionStatus.REPLACED,
            )
    }

    private fun CompanyDocumentVersionReadSnapshot.toResult() =
        CompanyDocumentVersionResult(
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
            status,
            failureCode,
            current,
        )
}
