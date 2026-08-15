package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import java.time.OffsetDateTime
import java.util.UUID

/** industry membership ACCEPT와 active membership lock을 소유한다. */
interface CompanyIndustryMembershipProposalDecisionPort {
    /** final-state 검증에 필요한 active industry ID를 bounded lock으로 읽는다. */
    fun lockActiveIndustryIds(companyId: Long): Set<Long>

    /** NARA source와 membership version을 검증해 write 없는 ACCEPT plan을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyIndustryMembershipAcceptPreparation

    /** 준비된 membership current/history/provenance 변경을 적용한다. */
    fun apply(
        preparation: CompanyIndustryMembershipAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    )
}

/** industry membership ACCEPT 준비 성공 또는 target stale을 구분한다. */
sealed interface CompanyIndustryMembershipAcceptPreparation {
    data class Ready(
        val itemId: UUID,
        val action: CompanyProfileChangeAction,
        val companyId: Long,
        val membershipId: Long?,
        val industryId: Long,
        val beforePrimary: Boolean,
        val resultingVersion: Long,
        val sourceRunId: UUID,
        val sourceStepId: UUID,
        val sourceObservationId: Long?,
        val observedAt: OffsetDateTime?,
    ) : CompanyIndustryMembershipAcceptPreparation

    data object TargetConflict : CompanyIndustryMembershipAcceptPreparation
}
