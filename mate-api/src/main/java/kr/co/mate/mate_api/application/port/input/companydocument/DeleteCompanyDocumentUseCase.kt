package kr.co.mate.mate_api.application.port.input.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** 권한 있는 ACTIVE Account가 사업자등록증 series를 30일 복구 가능한 상태로 논리 삭제한다. */
fun interface DeleteCompanyDocumentUseCase {
    fun delete(command: DeleteCompanyDocumentCommand): DeleteCompanyDocumentResult
}

/** 삭제 대상은 인증 principal의 Account와 경로의 document 식별자로만 지정한다. */
data class DeleteCompanyDocumentCommand(
    val accountId: Long,
    val documentId: UUID,
)

/** 최초 삭제와 권한 있는 멱등 재요청이 공유하는 DB 확정 시각이다. */
data class DeleteCompanyDocumentResult(
    val deletedAt: OffsetDateTime,
    val purgeAt: OffsetDateTime,
)
