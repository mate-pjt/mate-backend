package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import java.time.OffsetDateTime

/** 선택한 회사정보를 반영하기 전에 증명서와 현재값을 확인하고 회사를 갱신하는 경계다. */
interface CompanyProfileBasicInformationProposalDecisionPort {
    /** 근거 증명서와 모든 기존값을 확인하고, 아직 저장하지 않은 변경 계획을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
        decisionTime: OffsetDateTime,
    ): CompanyProfileBasicInformationProposalAcceptPreparation

    /** 선택된 회사정보 항목만 한 번에 회사에 반영한다. */
    fun apply(
        preparation: CompanyProfileBasicInformationProposalAcceptPreparation.Ready,
        decisionTime: OffsetDateTime,
    )
}

/** 변경 준비가 끝났는지, 검토하는 사이 회사정보가 먼저 바뀌었는지 구분한다. */
sealed interface CompanyProfileBasicInformationProposalAcceptPreparation {
    data class Ready(
        val companyId: Long,
        val changes: List<CompanyProfileBasicInformationAcceptedChange>,
        val addressRegionId: Long?,
    ) : CompanyProfileBasicInformationProposalAcceptPreparation

    data object TargetConflict : CompanyProfileBasicInformationProposalAcceptPreparation
}

/** 검증된 증명서에서 사용자가 반영하기로 선택한 회사정보 한 항목이다. */
data class CompanyProfileBasicInformationAcceptedChange(
    val field: CompanyProfileBasicInformationField,
    val beforeValue: String?,
    val afterValue: String,
)
