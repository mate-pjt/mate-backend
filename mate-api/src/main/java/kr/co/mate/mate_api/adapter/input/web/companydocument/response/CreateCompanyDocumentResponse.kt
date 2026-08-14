package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import java.time.OffsetDateTime
import java.util.UUID

/** 최초 회사 문서와 v1 UPLOAD_READY session을 사용자 API로 반환한다. */
data class CreateCompanyDocumentResponse(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: String,
    val upload: CompanyDocumentUploadResponse,
    val sessionExpiresAt: OffsetDateTime,
) {
    /** 중첩된 presigned URL과 checksum header를 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "CreateCompanyDocumentResponse(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, status=$status, sessionExpiresAt=$sessionExpiresAt, upload=[REDACTED])"
}

/** presigned URL과 브라우저가 PUT에 그대로 포함해야 하는 서명 header를 담는다. */
data class CompanyDocumentUploadResponse(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val expiresAt: OffsetDateTime,
) {
    /** bearer secret인 URL과 서명 header를 진단 문자열에 포함하지 않는다. */
    override fun toString(): String = "CompanyDocumentUploadResponse(method=$method, expiresAt=$expiresAt, signing=[REDACTED])"
}

/** application result를 storage 내부 위치가 없는 외부 응답으로 바꾼다. */
fun CreateCompanyDocumentResult.toResponse(): CreateCompanyDocumentResponse =
    CreateCompanyDocumentResponse(
        documentId = documentId,
        versionId = versionId,
        versionNumber = versionNumber,
        status = status.name,
        upload = CompanyDocumentUploadResponse(upload.method, upload.url, upload.headers, upload.expiresAt),
        sessionExpiresAt = sessionExpiresAt,
    )
