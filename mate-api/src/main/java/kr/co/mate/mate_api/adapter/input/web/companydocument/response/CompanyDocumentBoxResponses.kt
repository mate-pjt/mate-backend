package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxItemResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageResult
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 서류함 화면에 반환하는 현재 page와 전체 문서 수다. */
data class CompanyDocumentBoxPageResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val content: List<CompanyDocumentBoxItemResponse>,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val page: Int,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "100")
    val size: Int,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val totalElements: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val totalPages: Int,
)

/** 원본 저장 위치와 OCR 값을 제외한 회사 서류함 한 행의 HTTP 계약이다. */
data class CompanyDocumentBoxItemResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val documentId: UUID,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val documentType: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val versionId: UUID,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
    val versionNumber: Int,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val status: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val filename: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val contentType: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0")
    val sizeBytes: Long,
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
    val pageCount: Int?,
    @field:Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
    val uploaderDisplayName: String?,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val uploadedAt: OffsetDateTime,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val modifiedAt: OffsetDateTime,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val current: Boolean,
    /** 표시 판본과 무관하게 이 서류의 판본 중 하나가 현재 회사 인증 근거이면 참이다. */
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val verificationEvidence: Boolean = false,
)

/** application 결과를 필수값과 nullable 값이 명시된 HTTP page 계약으로 바꾼다. */
fun CompanyDocumentBoxPageResult.toResponse() =
    CompanyDocumentBoxPageResponse(
        content = content.map(CompanyDocumentBoxItemResult::toResponse),
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
    )

private fun CompanyDocumentBoxItemResult.toResponse() =
    CompanyDocumentBoxItemResponse(
        documentId,
        documentType.name,
        versionId,
        versionNumber,
        status.name,
        filename,
        contentType,
        sizeBytes,
        pageCount,
        uploaderDisplayName,
        uploadedAt,
        modifiedAt,
        current,
        verificationEvidence,
    )
