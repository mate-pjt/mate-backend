package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentResult
import java.time.OffsetDateTime

data class DeleteCompanyDocumentResponse(
    val deletedAt: OffsetDateTime,
    val purgeAt: OffsetDateTime,
    /** 이번 삭제로 회사 인증을 해제했을 때만 참이며 재삭제는 거짓이다. */
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val verificationRevoked: Boolean = false,
)

/**
 * @receiver 삭제 트랜잭션이 확정한 정리 일정과 인증 변경 결과
 * @return 삭제 직후 안내할 두 시각과 이번 요청의 인증 해제 여부
 */
fun DeleteCompanyDocumentResult.toResponse() = DeleteCompanyDocumentResponse(deletedAt, purgeAt, verificationRevoked)
