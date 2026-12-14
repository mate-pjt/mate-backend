package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 삭제 권한이 없거나 문서가 없는 경우를 같은 안전한 404 계약으로 변환한다. */
@Service
class DeleteCompanyDocumentService(
    private val persistencePort: CompanyDocumentDeletionPersistencePort,
) : DeleteCompanyDocumentUseCase {
    override fun delete(command: DeleteCompanyDocumentCommand): DeleteCompanyDocumentResult =
        when (
            val outcome =
                persistencePort.delete(
                    DeleteCompanyDocumentPersistenceCommand(command.accountId, command.documentId),
                )
        ) {
            is CompanyDocumentDeletionOutcome.Deleted ->
                DeleteCompanyDocumentResult(outcome.deletedAt, outcome.purgeAt, outcome.verificationRevoked)
            CompanyDocumentDeletionOutcome.NotFound -> throw MateException(CompanyDocumentErrorCode.NOT_FOUND)
        }
}
