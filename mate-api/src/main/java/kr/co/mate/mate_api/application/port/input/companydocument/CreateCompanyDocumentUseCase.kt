package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 인증된 Account의 최초 사업자등록증 문서와 v1 업로드 티켓을 만든다. */
fun interface CreateCompanyDocumentUseCase {
    /** 같은 Account·멱등 키·정규화 요청은 같은 문서와 version 식별자로 반환한다. */
    fun create(command: CreateCompanyDocumentCommand): CreateCompanyDocumentResult
}

/** 웹 계층에서 검증된 Account와 멱등 키, 정규화할 업로드 metadata를 전달한다. */
data class CreateCompanyDocumentCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val upload: CompanyDocumentUpload,
)

/** 브라우저가 비공개 저장소에 직접 PUT할 때 필요한 서명 정보다. */
data class CompanyDocumentUploadTicket(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val expiresAt: OffsetDateTime,
) {
    /** bearer secret인 presigned URL과 checksum header가 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "CompanyDocumentUploadTicket(method=$method, expiresAt=$expiresAt, signing=[REDACTED])"
}

/** 최초 문서·v1 식별자와 UPLOAD_READY session 수명주기를 API 계층으로 반환한다. */
data class CreateCompanyDocumentResult(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
    val upload: CompanyDocumentUploadTicket,
    val sessionExpiresAt: OffsetDateTime,
) {
    /** 중첩된 presigned URL이 진단 문자열로 직렬화되지 않게 한다. */
    override fun toString(): String =
        "CreateCompanyDocumentResult(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, status=$status, sessionExpiresAt=$sessionExpiresAt, upload=[REDACTED])"
}
