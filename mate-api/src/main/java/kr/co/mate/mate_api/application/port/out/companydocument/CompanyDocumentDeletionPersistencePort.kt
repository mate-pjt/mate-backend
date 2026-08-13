package kr.co.mate.mate_api.application.port.out.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** document row lock 아래에서 삭제 권한과 ACTIVE→DELETED 전이를 원자적으로 확정한다. */
fun interface CompanyDocumentDeletionPersistencePort {
    fun delete(command: DeleteCompanyDocumentPersistenceCommand): CompanyDocumentDeletionOutcome
}

data class DeleteCompanyDocumentPersistenceCommand(
    val accountId: Long,
    val documentId: UUID,
)

/** 존재 여부를 숨기는 404와 삭제 시각을 보존하는 성공 결과만 외부 계층에 전달한다. */
sealed interface CompanyDocumentDeletionOutcome {
    data class Deleted(
        val deletedAt: OffsetDateTime,
        val purgeAt: OffsetDateTime,
    ) : CompanyDocumentDeletionOutcome

    data object NotFound : CompanyDocumentDeletionOutcome
}
