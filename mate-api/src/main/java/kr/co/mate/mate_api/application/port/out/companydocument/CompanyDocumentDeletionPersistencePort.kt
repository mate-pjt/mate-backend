package kr.co.mate.mate_api.application.port.out.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** 사업자번호와 회사, 서류를 순서대로 잠그고 삭제와 인증 해제를 함께 확정한다. */
fun interface CompanyDocumentDeletionPersistencePort {
    /**
     * @param command 삭제 권한을 검사할 계정과 논리 서류
     * @return 권한이 없으면 미존재와 같은 결과. 충돌 시 새 삭제나 인증 변경 없이 거절한다.
     */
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
        /** 이번 삭제로 회사 인증을 해제했을 때만 참이며 재삭제는 거짓이다. */
        val verificationRevoked: Boolean = false,
    ) : CompanyDocumentDeletionOutcome

    data object NotFound : CompanyDocumentDeletionOutcome
}
