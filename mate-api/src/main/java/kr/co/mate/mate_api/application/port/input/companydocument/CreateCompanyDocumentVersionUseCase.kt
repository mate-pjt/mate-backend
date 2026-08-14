package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import java.util.UUID

/** 기존 사업자등록증 series의 current를 유지한 채 새 교체 후보 upload session을 만든다. */
fun interface CreateCompanyDocumentVersionUseCase {
    fun create(command: CreateCompanyDocumentVersionCommand): CreateCompanyDocumentResult
}

/** 인증 Account, 교체 기준 version과 멱등 요청을 application 경계로 전달한다. */
data class CreateCompanyDocumentVersionCommand(
    val accountId: Long,
    val documentId: UUID,
    val replacesVersionId: UUID,
    val idempotencyKey: UUID,
    val upload: CompanyDocumentUpload,
) {
    override fun toString(): String =
        "CreateCompanyDocumentVersionCommand(accountId=$accountId, documentId=$documentId, " +
            "replacesVersionId=$replacesVersionId, idempotencyKey=$idempotencyKey, metadata=[REDACTED])"
}
