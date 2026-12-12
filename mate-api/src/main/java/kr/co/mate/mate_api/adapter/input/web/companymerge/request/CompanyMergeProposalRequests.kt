package kr.co.mate.mate_api.adapter.input.web.companymerge.request

import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision

/** 최초 제안 요청이다. revision은 양수이며 메시지는 선택 입력이다. */
data class ProposeCompanyMergeRequest(
    @field:Positive val expectedRevision: Long,
    @field:Size(max = 1000) val message: String? = null,
)

/** 제안 응답 요청이다. DECLINE 사유 필수 여부는 application 입력 계약에서 검사한다. */
data class RespondToCompanyMergeProposalRequest(
    @field:Positive val expectedRevision: Long,
    val decision: CompanyMergeProposalResponseDecision,
    @field:Size(max = 500) val reason: String? = null,
    val roundId: Long? = null,
)
