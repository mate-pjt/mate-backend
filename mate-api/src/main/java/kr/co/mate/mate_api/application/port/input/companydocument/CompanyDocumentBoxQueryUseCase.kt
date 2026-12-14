package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 서류함 화면에 필요한 문서 page를 조회한다. */
fun interface CompanyDocumentBoxQueryUseCase {
    /** 요청 계정이 회사 서류를 관리할 수 있을 때 안전한 문서 표시 정보만 반환한다. */
    fun findPage(query: CompanyDocumentBoxPageQuery): CompanyDocumentBoxPageResult
}

/** 회사 서류함 조회에 필요한 요청 계정, 회사, page 범위다. */
data class CompanyDocumentBoxPageQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val page: Int,
    val size: Int,
)

/** 회사 서류함의 현재 page와 전체 문서 수다. */
data class CompanyDocumentBoxPageResult(
    val content: List<CompanyDocumentBoxItemResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements + size - 1L) / size).toInt()
}

/** 회사 서류함 한 행에 필요한 공개 가능한 표시 버전 metadata다. */
data class CompanyDocumentBoxItemResult(
    val documentId: UUID,
    val documentType: CompanyDocumentType,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
    val filename: String,
    val contentType: String,
    val sizeBytes: Long,
    val pageCount: Int?,
    val uploaderDisplayName: String?,
    val uploadedAt: OffsetDateTime,
    val modifiedAt: OffsetDateTime,
    val current: Boolean,
    /** 표시 판본과 무관하게 이 서류의 판본 중 하나가 현재 회사 인증 근거이면 참이다. */
    val verificationEvidence: Boolean = false,
)
