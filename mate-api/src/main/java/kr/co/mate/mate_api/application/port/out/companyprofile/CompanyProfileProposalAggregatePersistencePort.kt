package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import java.time.OffsetDateTime
import java.util.UUID

/** Proposal 생성 source와 무관한 item 상태 집계와 header version 갱신 경계다. */
interface CompanyProfileProposalAggregatePersistencePort {
    /** Bounded item 상태 집계를 proposal별로 반환한다. */
    fun findItemStatusCounts(proposalIds: Set<UUID>): Map<UUID, Map<CompanyProfileProposalItemStatus, Int>>

    /** 계산된 aggregate 상태를 저장하고 header version을 증가시킨다. */
    fun updateStatus(
        proposalId: UUID,
        status: CompanyProfileProposalStatus,
        now: OffsetDateTime,
    )
}
