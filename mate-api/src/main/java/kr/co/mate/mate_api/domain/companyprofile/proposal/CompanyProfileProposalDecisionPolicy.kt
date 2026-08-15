package kr.co.mate.mate_api.domain.companyprofile.proposal

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import java.util.UUID

/** 변경 제안 항목에 내릴 수 있는 관리자 결정이다. */
enum class CompanyProfileProposalDecision {
    ACCEPT,
    REJECT,
}

/** INDUSTRY proposal의 서로 충돌하지 않는 typed target 종류다. */
enum class CompanyProfileIndustryProposalItemType {
    MEMBERSHIP,
    REPRESENTATIVE_STATE,
}

/** 결정 전 company industry의 active membership과 대표 상태다. */
data class CompanyProfileIndustryDecisionState(
    val activeIndustryIds: Set<Long>,
    val representativeStatus: CompanyIndustryRepresentativeStatus,
    val representativeIndustryId: Long?,
)

/** batch 안에서 ACCEPT할 INDUSTRY 변경의 최소 typed 값이다. */
sealed interface CompanyProfileIndustryAcceptedChange {
    val itemId: UUID

    data class Membership(
        override val itemId: UUID,
        val action: CompanyProfileChangeAction,
        val industryId: Long,
    ) : CompanyProfileIndustryAcceptedChange

    data class Representative(
        override val itemId: UUID,
        val status: CompanyIndustryRepresentativeStatus,
        val industryId: Long?,
    ) : CompanyProfileIndustryAcceptedChange
}

/** INDUSTRY batch의 최종 상태 의존성을 모든 write 전에 검증한다. */
object CompanyProfileProposalDecisionPolicy {
    /** membership 변경을 먼저 가상 적용한 뒤 representative target이 최종 active인지 확인한다. */
    fun validateIndustryFinalState(
        current: CompanyProfileIndustryDecisionState,
        changes: List<CompanyProfileIndustryAcceptedChange>,
    ): Boolean {
        val active = current.activeIndustryIds.toMutableSet()
        changes.filterIsInstance<CompanyProfileIndustryAcceptedChange.Membership>().forEach { change ->
            when (change.action) {
                CompanyProfileChangeAction.ADD -> active += change.industryId
                CompanyProfileChangeAction.REMOVE -> active -= change.industryId
                CompanyProfileChangeAction.UPDATE -> return false
            }
        }
        val representatives = changes.filterIsInstance<CompanyProfileIndustryAcceptedChange.Representative>()
        if (representatives.size > 1) return false
        val representative = representatives.singleOrNull()
        val finalStatus = representative?.status ?: current.representativeStatus
        val finalIndustryId = representative?.industryId ?: current.representativeIndustryId
        return when (finalStatus) {
            CompanyIndustryRepresentativeStatus.SELECTED -> finalIndustryId != null && finalIndustryId in active
            CompanyIndustryRepresentativeStatus.NONE -> finalIndustryId == null
            CompanyIndustryRepresentativeStatus.UNDETERMINED -> finalIndustryId == null
        }
    }
}
