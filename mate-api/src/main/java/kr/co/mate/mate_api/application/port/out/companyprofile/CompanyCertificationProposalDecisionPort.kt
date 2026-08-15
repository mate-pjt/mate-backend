package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** certification ACCEPT의 target/source lock·typed history/current/provenance 쓰기 경계다. */
interface CompanyCertificationProposalDecisionPort {
    /** source와 target version을 잠금 검증하고 write 없는 ACCEPT plan을 만든다. */
    fun prepare(
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
    ): CompanyCertificationProposalAcceptPreparation

    /** 준비된 current/history/provenance 변경을 같은 transaction에서 적용한다. */
    fun apply(
        preparation: CompanyCertificationProposalAcceptPreparation.Ready,
        accountId: Long,
        now: OffsetDateTime,
    )
}

/** certification ACCEPT 준비 성공 또는 target stale을 구분한다. */
sealed interface CompanyCertificationProposalAcceptPreparation {
    data class Ready(
        val action: CompanyProfileChangeAction,
        val companyId: Long,
        val valueId: UUID,
        val type: ProcurementCompanyCertificationType,
        val beforeStatus: CompanyProfileCertificationStatus?,
        val afterStatus: CompanyProfileCertificationStatus?,
        val resultingVersion: Long,
        val sourceSnapshotId: UUID,
        val sourceObservationId: Long?,
        val sourceSnapshotDate: LocalDate,
        val existing: Boolean,
    ) : CompanyCertificationProposalAcceptPreparation

    data object TargetConflict : CompanyCertificationProposalAcceptPreparation
}
