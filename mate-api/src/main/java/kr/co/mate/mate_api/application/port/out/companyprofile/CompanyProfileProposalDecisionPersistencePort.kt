package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/** proposal·item row lock과 item/header 결정 상태 쓰기만 소유한다. */
interface CompanyProfileProposalDecisionPersistencePort {
    /** company row를 먼저 잠그고 존재 여부를 반환한다. */
    fun lockCompany(companyId: Long): Boolean

    /** 요청 company 소유 proposal header를 잠근다. */
    fun lockProposal(
        companyId: Long,
        proposalId: UUID,
    ): LockedCompanyProfileProposal?

    /** batch item을 deterministic order로 잠그고 typed payload를 반환한다. */
    fun lockItems(
        companyId: Long,
        proposalId: UUID,
        itemIds: List<UUID>,
    ): List<LockedCompanyProfileProposalItem>

    /** 같은 transaction의 모든 결정 write가 공유할 PostgreSQL 현재 시각을 반환한다. */
    fun currentDatabaseTime(): OffsetDateTime

    /** 검증 완료된 item 결정을 expected item version CAS로 기록한다. */
    fun applyDecisions(
        decisions: List<CompanyProfileProposalStoredDecision>,
        accountId: Long,
        now: OffsetDateTime,
    )

    /** item 상태 집계 결과를 proposal header에 반영한다. */
    fun updateAggregate(
        proposalId: UUID,
        status: CompanyProfileProposalStatus,
        now: OffsetDateTime,
    )
}

/** 결정 transaction이 잠근 proposal header의 source scope다. */
data class LockedCompanyProfileProposal(
    val id: UUID,
    val companyId: Long,
    val status: CompanyProfileProposalStatus,
    val version: Long,
    val lifecycleFloor: OffsetDateTime,
    val sourceType: String,
    val sourceSnapshotId: UUID?,
    val sourceRunId: UUID?,
    val sourceStepId: UUID?,
    val sourceDocumentId: UUID? = null,
    val sourceDocumentVersionId: UUID? = null,
    val sourceOcrResultId: UUID? = null,
)

/** 결정 transaction이 잠근 item의 typed target/source 값이다. */
@Suppress("LongParameterList")
data class LockedCompanyProfileProposalItem(
    val id: UUID,
    val version: Long,
    val lifecycleFloor: OffsetDateTime,
    val fieldType: CompanyProfileProposalFieldType,
    val industryItemType: CompanyProfileIndustryProposalItemType?,
    val action: CompanyProfileChangeAction,
    val status: CompanyProfileProposalItemStatus,
    val expectedTargetVersion: Long,
    val displayIndustryId: Long?,
    val normalizedSourceName: String?,
    val certificationType: ProcurementCompanyCertificationType?,
    val beforeAmountKrw: BigDecimal?,
    val afterAmountKrw: BigDecimal?,
    val beforeRepresentativeLicense: Boolean?,
    val afterRepresentativeLicense: Boolean?,
    val beforeCertificationStatus: CompanyProfileCertificationStatus?,
    val afterCertificationStatus: CompanyProfileCertificationStatus?,
    val sourceCapabilityObservationId: Long?,
    val sourceCertificationObservationId: Long?,
    val industryId: Long?,
    val beforeIndustryPresent: Boolean?,
    val afterIndustryPresent: Boolean?,
    val beforeRepresentativeStatus: CompanyIndustryRepresentativeStatus?,
    val afterRepresentativeStatus: CompanyIndustryRepresentativeStatus?,
    val beforeRepresentativeIndustryId: Long?,
    val afterRepresentativeIndustryId: Long?,
    val sourceIndustryObservationId: Long?,
    val basicField: CompanyProfileBasicInformationField? = null,
    val beforeTextValue: String? = null,
    val afterTextValue: String? = null,
) {
    override fun toString(): String =
        "LockedCompanyProfileProposalItem(id=$id, version=$version, fieldType=$fieldType, status=$status, values=[REDACTED])"
}

/** item optimistic token과 ACCEPT/REJECT 결정을 persistence에 전달한다. */
data class CompanyProfileProposalStoredDecision(
    val itemId: UUID,
    val expectedItemVersion: Long,
    val decision: CompanyProfileProposalDecision,
)
