package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import java.time.OffsetDateTime
import java.util.UUID

/** authoritative representative state ACCEPT를 쓰며 legacy is_primary를 변경하지 않는다. */
interface CompanyIndustryRepresentativeProposalDecisionPort {
    /** authoritative representative state를 잠그고 현재 선택 업종을 반환한다. */
    fun lockCurrent(companyId: Long): CompanyIndustryRepresentativeCurrent

    /** NARA source와 representative version을 검증해 write 없는 ACCEPT plan을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
        current: CompanyIndustryRepresentativeCurrent,
    ): CompanyIndustryRepresentativeAcceptPreparation

    /** authoritative representative state/history/provenance를 적용하며 is_primary는 변경하지 않는다. */
    fun apply(
        preparation: CompanyIndustryRepresentativeAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    )
}

/** representative ACCEPT 준비 성공 또는 target stale을 구분한다. */
sealed interface CompanyIndustryRepresentativeAcceptPreparation {
    data class Ready(
        val itemId: UUID,
        val companyId: Long,
        val before: CompanyIndustryRepresentativeCurrent,
        val afterStatus: CompanyIndustryRepresentativeStatus,
        val afterCompanyIndustryId: Long?,
        val afterIndustryId: Long?,
        val resultingVersion: Long,
        val sourceRunId: UUID,
        val sourceStepId: UUID,
        val sourceObservationId: Long?,
        val observedAt: OffsetDateTime,
    ) : CompanyIndustryRepresentativeAcceptPreparation

    data object TargetConflict : CompanyIndustryRepresentativeAcceptPreparation
}
