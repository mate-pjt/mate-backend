package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import java.time.OffsetDateTime
import java.util.UUID

/** G2B report proposal 생성과 report 범위 supersession만 소유한다. */
interface CompanyProfileReportProposalPersistencePort {
    /** report family의 pending capability/certification item만 bounded lock으로 읽는다. */
    fun findPendingForUpdate(companyId: Long): List<CompanyProfilePendingProposalItem>

    /** 이전 report pending item을 새 authoritative snapshot으로 supersede한다. */
    fun supersedeBySnapshot(
        items: List<CompanyProfilePendingProposalItem>,
        snapshotId: UUID,
        now: OffsetDateTime,
    )

    /** report source header와 typed capability/certification item을 저장한다. */
    fun insert(command: InsertCompanyProfileProposalCommand)
}

/** Report 범위 pending proposal item의 aggregate 식별자다. */
data class CompanyProfilePendingProposalItem(
    val id: UUID,
    val proposalId: UUID,
    val fieldType: CompanyProfileProposalFieldType,
    val targetKey: String,
)

/** 한 report snapshot에서 발견한 proposal header와 item 저장 명령이다. */
data class InsertCompanyProfileProposalCommand(
    val id: UUID,
    val companyId: Long,
    val sourceSnapshotId: UUID,
    val baselineSnapshotId: UUID?,
    val items: List<CompanyProfileProposalItemCreateCommand>,
    val now: OffsetDateTime,
)

/** report proposal 생성 단계의 family별 typed item 계약이다. */
sealed interface CompanyProfileProposalItemCreateCommand {
    val id: UUID
    val action: CompanyProfileChangeAction
    val targetKey: String
    val expectedTargetVersion: Long
}

/** capability amount/representative 관측의 typed proposal item이다. */
data class CompanyProfileCapabilityProposalItemCreateCommand(
    override val id: UUID,
    override val action: CompanyProfileChangeAction,
    override val targetKey: String,
    override val expectedTargetVersion: Long,
    val current: CompanyProfileCapabilityCurrent?,
    val candidate: CompanyProfileCapabilityCandidate?,
) : CompanyProfileProposalItemCreateCommand

/** public certification tri-state 관측의 typed proposal item이다. */
data class CompanyProfileCertificationProposalItemCreateCommand(
    override val id: UUID,
    override val action: CompanyProfileChangeAction,
    override val targetKey: String,
    override val expectedTargetVersion: Long,
    val current: CompanyProfileCertificationCurrent?,
    val candidate: CompanyProfileCertificationCandidate?,
) : CompanyProfileProposalItemCreateCommand
