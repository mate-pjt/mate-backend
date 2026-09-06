package kr.co.mate.mate_api.domain.companymerge

import java.time.OffsetDateTime

/** 상대 회사의 구성원 정보 없이 공개할 최초 제안 내용과 응답 기한이다. */
data class CompanyMergeProposal(
    val message: String?,
    val proposedAt: OffsetDateTime,
    val responseDueAt: OffsetDateTime,
)

/** 회사가 남긴 과거 응답이다. 이후 재검토나 최종화에서도 응답 시각과 사유를 보존한다. */
data class CompanyMergeProposalResponse(
    val decision: CompanyMergeProposalResponseDecision,
    val respondedAt: OffsetDateTime,
    val reason: String?,
)
