package kr.co.mate.mate_api.application.port.input.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** 서류를 논리 삭제하고 해당 서류로 인증한 회사는 미인증으로 전환한다. */
fun interface DeleteCompanyDocumentUseCase {
    /**
     * 권한이 없거나 문서가 없으면 404로 거절한다. 진행 중인 통합 또는 번호 충돌은 전체를 되돌리고 409로 알린다.
     *
     * @param command 로그인한 계정과 삭제할 서류
     * @return 최초 삭제 시각, 정리 예정 시각과 이번 요청의 인증 해제 여부
     */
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
    /** 이번 삭제로 회사 인증을 해제했을 때만 참이며 재삭제는 거짓이다. */
    val verificationRevoked: Boolean = false,
)
