package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadResult
import java.util.UUID

/** 업로드 검증을 마치고 OCR 대기열에 들어간 문서 version의 안전한 외부 응답이다. */
data class CompleteCompanyDocumentUploadResponse(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: String,
)

/** application result에서 저장소 내부 식별자를 제외한 외부 완료 응답을 만든다. */
fun CompleteCompanyDocumentUploadResult.toResponse(): CompleteCompanyDocumentUploadResponse =
    CompleteCompanyDocumentUploadResponse(documentId, versionId, versionNumber, status.name)
