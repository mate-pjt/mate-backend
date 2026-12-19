package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 회사에 연결된 활성 문서의 표시 버전을 page 단위로 읽는다. */
fun interface CompanyDocumentBoxQueryPort {
    /** 같은 조건으로 계산한 문서 목록과 전체 문서 수를 반환한다. */
    fun findPage(query: CompanyDocumentBoxPageReadQuery): CompanyDocumentBoxPageReadModel
}

/** DB page 조회에 필요한 회사 ID와 offset 계산 기준이다. */
data class CompanyDocumentBoxPageReadQuery(
    val companyId: Long,
    val page: Int,
    val size: Int,
) {
    val offset: Int = (page.toLong() * size).toInt()
}

/** DB에서 읽은 현재 page와 같은 조건의 전체 문서 수다. */
data class CompanyDocumentBoxPageReadModel(
    val content: List<CompanyDocumentBoxItemReadModel>,
    val totalElements: Long,
)

/** 저장소 식별자와 OCR 원문을 제외한 문서 목록 전용 read model이다. */
data class CompanyDocumentBoxItemReadModel(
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
