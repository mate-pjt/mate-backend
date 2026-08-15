package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import java.time.OffsetDateTime
import java.util.UUID

/** INDUSTRY pending lock·run supersession·typed item 저장만 소유하는 persistence 경계다. */
interface CompanyIndustryProposalPersistencePort {
    /** 회사의 pending INDUSTRY item만 bounded row lock으로 읽는다. */
    fun findPendingForUpdate(companyId: Long): List<CompanyIndustryPendingProposalItem>

    /** 이전 pending INDUSTRY item을 새 NARA run 근거로 supersede한다. */
    fun supersedeByRun(
        items: List<CompanyIndustryPendingProposalItem>,
        runId: UUID,
        now: OffsetDateTime,
    )

    /** NARA source proposal header와 typed INDUSTRY item을 저장한다. */
    fun insert(command: InsertCompanyIndustryProposalCommand)
}

/** supersession과 aggregate 상태 갱신에 필요한 pending item 식별자다. */
data class CompanyIndustryPendingProposalItem(
    val id: UUID,
    val proposalId: UUID,
    val targetKey: String,
)

/** 한 NARA run에서 발견한 업종 변경 proposal을 저장하는 명령이다. */
data class InsertCompanyIndustryProposalCommand(
    val id: UUID,
    val companyId: Long,
    val sourceRunId: UUID,
    val sourceStepId: UUID,
    val baselineRunId: UUID?,
    val items: List<CompanyIndustryProposalItemCreateCommand>,
    val now: OffsetDateTime,
) {
    init {
        require(items.isNotEmpty() && items.size <= 2001) { "Industry proposal items must be bounded" }
    }
}

/** membership과 대표 상태 payload를 구분하는 typed INDUSTRY item 계약이다. */
sealed interface CompanyIndustryProposalItemCreateCommand {
    val id: UUID
    val targetKey: String
    val expectedTargetVersion: Long
}

/** active membership의 ADD 또는 REMOVE를 제안하는 typed item이다. */
data class CompanyIndustryMembershipProposalItemCreateCommand(
    override val id: UUID,
    override val targetKey: String,
    override val expectedTargetVersion: Long,
    val action: CompanyProfileChangeAction,
    val industryId: Long,
    val sourceObservationId: Long?,
) : CompanyIndustryProposalItemCreateCommand

/** 대표 상태의 명시적 UPDATE를 제안하는 typed item이다. */
data class CompanyIndustryRepresentativeProposalItemCreateCommand(
    override val id: UUID,
    override val targetKey: String,
    override val expectedTargetVersion: Long,
    val beforeStatus: CompanyIndustryRepresentativeStatus,
    val beforeIndustryId: Long?,
    val afterStatus: CompanyIndustryRepresentativeStatus,
    val afterIndustryId: Long?,
    val sourceObservationId: Long?,
) : CompanyIndustryProposalItemCreateCommand
