package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** capability ACCEPT의 target/source lock·typed history/current/provenance 쓰기 경계다. */
interface CompanyCapabilityProposalDecisionPort {
    /** source와 target version을 잠금 검증하고 write 없는 ACCEPT plan을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyCapabilityProposalAcceptPreparation

    /** 준비된 current/history/provenance 변경을 같은 transaction에서 적용한다. */
    fun apply(
        preparation: CompanyCapabilityProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    )
}

/** capability ACCEPT 준비 성공 또는 target stale을 구분한다. */
sealed interface CompanyCapabilityProposalAcceptPreparation {
    data class Ready(
        val action: CompanyProfileChangeAction,
        val companyId: Long,
        val entryId: UUID,
        val displayIndustryId: Long,
        val normalizedSourceName: String,
        val assessmentSubjectName: String,
        val beforeAmountKrw: BigDecimal?,
        val afterAmountKrw: BigDecimal?,
        val assessmentYear: Int?,
        val beforeRepresentativeLicense: Boolean?,
        val afterRepresentativeLicense: Boolean?,
        val resultingVersion: Long,
        val sourceSnapshotId: UUID,
        val sourceObservationId: Long?,
        val sourceSnapshotDate: LocalDate,
        val existing: Boolean,
        /** 대표면허만 먼저 수락하면 현재 평가액과 그 근거는 바꾸지 않고 면허 이력에만 새 보고서를 연결한다. */
        val amountDeferred: Boolean = false,
    ) : CompanyCapabilityProposalAcceptPreparation

    data object TargetConflict : CompanyCapabilityProposalAcceptPreparation
}
