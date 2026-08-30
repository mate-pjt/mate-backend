package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import java.time.OffsetDateTime

/** BASIC_INFORMATION ACCEPT batch의 source/current 검증과 회사 row 단일 갱신 경계다. */
interface CompanyProfileBasicInformationProposalDecisionPort {
    /** certificate source와 모든 before 값을 검증하고 write 없는 회사 기본정보 변경 계획을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
        decisionTime: OffsetDateTime,
    ): CompanyProfileBasicInformationProposalAcceptPreparation

    /** 선택된 기본정보 필드만 회사 row 한 번의 UPDATE로 적용한다. */
    fun apply(
        preparation: CompanyProfileBasicInformationProposalAcceptPreparation.Ready,
        decisionTime: OffsetDateTime,
    )
}

/** BASIC_INFORMATION ACCEPT batch 준비 성공 또는 현재 회사값 stale을 구분한다. */
sealed interface CompanyProfileBasicInformationProposalAcceptPreparation {
    data class Ready(
        val companyId: Long,
        val changes: List<CompanyProfileBasicInformationAcceptedChange>,
        val addressRegionId: Long?,
    ) : CompanyProfileBasicInformationProposalAcceptPreparation

    data object TargetConflict : CompanyProfileBasicInformationProposalAcceptPreparation
}

/** 검증된 증명서 값을 반영할 하나의 선택 회사 기본정보 필드다. */
data class CompanyProfileBasicInformationAcceptedChange(
    val field: CompanyProfileBasicInformationField,
    val beforeValue: String?,
    val afterValue: String,
)
