package kr.co.mate.mate_api.domain.companyprofile.proposal

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import java.math.BigDecimal
import java.util.UUID

/** 변경 제안 항목에 내릴 수 있는 관리자 결정이다. */
enum class CompanyProfileProposalDecision {
    ACCEPT,
    REJECT,
}

/** 시공능력 변경 제안에서 먼저 수락할 수 있는 값이다. */
enum class CompanyCapabilityProposalField {
    AMOUNT_KRW,
    REPRESENTATIVE_LICENSE,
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

/** 변경 제안 조회와 결정 처리에서 같은 선택 기준을 적용한다. */
object CompanyProfileProposalDecisionPolicy {
    /**
     * 수락 후에도 결정할 값이 하나 남을 때만 항목을 나눠 수락할 수 있다.
     *
     * @param fieldType 시공능력 외의 제안은 항목 단위로만 결정한다.
     * @param action 기존 값의 수정에만 선택을 허용한다.
     * @param status 결정 대기 중인 항목만 선택할 수 있다.
     * @param beforeAmountKrw 현재 확정한 평가액(원)
     * @param afterAmountKrw 보고서의 평가액(원)
     * @param beforeLicense 기존 대표면허 여부. null은 미확인이다.
     * @param afterLicense 보고서의 대표면허 여부. 미확인으로의 변경도 포함한다.
     * @return 평가액과 대표면허가 모두 바뀐 대기 중인 수정 제안이면 true
     */
    fun canSelectCapabilityFields(
        fieldType: CompanyProfileProposalFieldType,
        action: CompanyProfileChangeAction,
        status: CompanyProfileProposalItemStatus,
        beforeAmountKrw: BigDecimal?,
        afterAmountKrw: BigDecimal?,
        beforeLicense: Boolean?,
        afterLicense: Boolean?,
    ): Boolean =
        fieldType == CompanyProfileProposalFieldType.CAPABILITY_AMOUNT &&
            action == CompanyProfileChangeAction.UPDATE &&
            status == CompanyProfileProposalItemStatus.PENDING &&
            beforeAmountKrw != null &&
            afterAmountKrw != null &&
            beforeAmountKrw.compareTo(afterAmountKrw) != 0 &&
            beforeLicense != afterLicense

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
