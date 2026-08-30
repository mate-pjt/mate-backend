package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** proposal header page와 bounded typed item을 persistence record 노출 없이 읽는다. */
interface CompanyProfileProposalQueryPort {
    /** company/status/page 조건에 맞는 bounded proposal page를 읽는다. */
    fun findPage(query: CompanyProfileProposalReadQuery): CompanyProfileProposalReadPage

    /** company scope 안의 proposal 하나와 bounded item을 읽는다. */
    fun findOne(
        companyId: Long,
        proposalId: UUID,
    ): CompanyProfileProposalReadModel?
}

/** persistence query에 전달하는 검증 완료된 offset/size와 status 집합이다. */
data class CompanyProfileProposalReadQuery(
    val companyId: Long,
    val statuses: Set<CompanyProfileProposalStatus>,
    val offset: Int,
    val size: Int,
)

/** persistence가 반환하는 proposal page read model이다. */
data class CompanyProfileProposalReadPage(
    val items: List<CompanyProfileProposalReadModel>,
    val totalElements: Long,
)

/** jOOQ record를 노출하지 않는 proposal header read model이다. */
data class CompanyProfileProposalReadModel(
    val proposalId: UUID,
    val status: CompanyProfileProposalStatus,
    val version: Long,
    val sourceType: String,
    val sourceSnapshotId: UUID?,
    val sourceSnapshotDate: LocalDate?,
    val sourceRunId: UUID?,
    val detectedAt: OffsetDateTime,
    val items: List<CompanyProfileProposalItemReadModel>,
    val sourceDocumentId: UUID? = null,
    val sourceDocumentVersionId: UUID? = null,
    val sourceDocumentVersionNumber: Int? = null,
    val sourceIssueDate: LocalDate? = null,
)

/** target 최신 상태까지 포함하는 proposal item read model이다. */
data class CompanyProfileProposalItemReadModel(
    val itemId: UUID,
    val version: Long,
    val fieldType: CompanyProfileProposalFieldType,
    val industryItemType: CompanyProfileIndustryProposalItemType?,
    val action: CompanyProfileChangeAction,
    val status: CompanyProfileProposalItemStatus,
    val target: CompanyProfileProposalTargetReadModel,
    val beforeValue: CompanyProfileProposalValueReadModel?,
    val afterValue: CompanyProfileProposalValueReadModel?,
    val currentTargetVersion: Long,
    val currentValue: CompanyProfileProposalValueReadModel?,
    val decidedAt: OffsetDateTime?,
) {
    override fun toString(): String =
        "CompanyProfileProposalItemReadModel(itemId=$itemId, version=$version, fieldType=$fieldType, status=$status, values=[REDACTED])"
}

/** family별 proposal target 식별 정보를 표현한다. */
sealed interface CompanyProfileProposalTargetReadModel {
    data class Capability(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
        val assessmentSubjectName: String,
    ) : CompanyProfileProposalTargetReadModel

    data class Certification(
        val type: ProcurementCompanyCertificationType,
    ) : CompanyProfileProposalTargetReadModel

    data class IndustryMembership(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
    ) : CompanyProfileProposalTargetReadModel

    data object IndustryRepresentative : CompanyProfileProposalTargetReadModel

    data class BasicInformation(
        val basicField: CompanyProfileBasicInformationField,
    ) : CompanyProfileProposalTargetReadModel
}

/** before/after/current 값을 family별 typed 형태로 표현한다. */
sealed interface CompanyProfileProposalValueReadModel {
    data class Capability(
        val amountKrw: BigDecimal,
        val representativeLicense: Boolean?,
        val assessmentYear: Int?,
    ) : CompanyProfileProposalValueReadModel {
        override fun toString(): String = "Capability(values=[REDACTED])"
    }

    data class Certification(
        val status: CompanyProfileCertificationStatus,
    ) : CompanyProfileProposalValueReadModel

    data class IndustryMembership(
        val present: Boolean,
    ) : CompanyProfileProposalValueReadModel

    data class IndustryRepresentative(
        val status: CompanyIndustryRepresentativeStatus,
        val industryId: Long?,
        val industryName: String?,
    ) : CompanyProfileProposalValueReadModel

    data class BasicInformation(
        val basicInformation: CompanyProfileBasicInformationValueReadModel,
    ) : CompanyProfileProposalValueReadModel
}

/** 회사 기본정보 proposal의 현재값 또는 증명서 후보 문자열이다. */
data class CompanyProfileBasicInformationValueReadModel(
    val value: String,
)
