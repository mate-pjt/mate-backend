package kr.co.mate.mate_api.application.port.input.companyprofile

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

/** active company ADMIN이 bounded 변경 제안 page를 조회하는 경계다. */
fun interface GetCompanyProfileChangeProposalsUseCase {
    /** 권한·status·page bound를 적용해 proposal page를 조회한다. */
    fun get(command: GetCompanyProfileChangeProposalsCommand): CompanyProfileChangeProposalPageResult
}

/** status 미지정 시 actionable aggregate 두 상태를 함께 조회한다. */
data class GetCompanyProfileChangeProposalsCommand(
    val accountId: Long,
    val companyId: Long,
    val status: CompanyProfileProposalStatus?,
    val page: Int,
    val size: Int,
)

/** bounded proposal header page와 전체 page 정보를 반환한다. */
data class CompanyProfileChangeProposalPageResult(
    val items: List<CompanyProfileChangeProposalResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
)

/** proposal header와 결정 가능한 typed item의 application 결과다. */
data class CompanyProfileChangeProposalResult(
    val proposalId: UUID,
    val status: CompanyProfileProposalStatus,
    val version: Long,
    val source: CompanyProfileProposalSourceResult,
    val detectedAt: OffsetDateTime,
    val items: List<CompanyProfileChangeProposalItemResult>,
)

/** proposal 근거가 report snapshot인지 NARA enrichment run인지 구분한다. */
enum class CompanyProfileProposalSourceType {
    G2B_REPORT,
    NARA_REGISTERED_INDUSTRIES,
    BUSINESS_REGISTRATION_CERTIFICATE,
}

/** 외부 원문 없이 source snapshot/run 또는 검증된 문서 revision 식별자와 관측 정보를 노출한다. */
data class CompanyProfileProposalSourceResult(
    val type: CompanyProfileProposalSourceType,
    val snapshotId: UUID?,
    val snapshotDate: LocalDate?,
    val runId: UUID?,
    val documentId: UUID? = null,
    val documentVersionId: UUID? = null,
    val versionNumber: Int? = null,
    val issueDate: LocalDate? = null,
)

/** item optimistic version과 target 최신 상태를 함께 제공하는 application 결과다. */
data class CompanyProfileChangeProposalItemResult(
    val itemId: UUID,
    val version: Long,
    val fieldType: CompanyProfileProposalFieldType,
    val industryItemType: CompanyProfileIndustryProposalItemType?,
    val action: CompanyProfileChangeAction,
    val status: CompanyProfileProposalItemStatus,
    val target: CompanyProfileProposalTargetResult,
    val beforeValue: CompanyProfileProposalValueResult?,
    val afterValue: CompanyProfileProposalValueResult?,
    val currentTargetVersion: Long,
    val currentValue: CompanyProfileProposalValueResult?,
    val decidedAt: OffsetDateTime?,
) {
    override fun toString(): String =
        "CompanyProfileChangeProposalItemResult(itemId=$itemId, version=$version, fieldType=$fieldType, status=$status, values=[REDACTED])"
}

/** capability/certification/industry target의 공개 식별 정보를 구분한다. */
sealed interface CompanyProfileProposalTargetResult {
    data class Capability(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
        val assessmentSubjectName: String,
    ) : CompanyProfileProposalTargetResult

    data class Certification(
        val type: ProcurementCompanyCertificationType,
    ) : CompanyProfileProposalTargetResult

    data class IndustryMembership(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
    ) : CompanyProfileProposalTargetResult

    data object IndustryRepresentative : CompanyProfileProposalTargetResult

    data class BasicInformation(
        val basicField: CompanyProfileBasicInformationField,
    ) : CompanyProfileProposalTargetResult
}

/** before/after/current의 family별 typed 값을 표현한다. */
sealed interface CompanyProfileProposalValueResult {
    data class Capability(
        val amountKrw: BigDecimal,
        val representativeLicense: Boolean?,
        /** report는 이 값을 관측하지 않으며 ACCEPT 시 current 값을 그대로 보존한다. */
        val assessmentYear: Int?,
    ) : CompanyProfileProposalValueResult {
        override fun toString(): String = "Capability(values=[REDACTED])"
    }

    data class Certification(
        val status: CompanyProfileCertificationStatus,
    ) : CompanyProfileProposalValueResult

    data class IndustryMembership(
        val present: Boolean,
    ) : CompanyProfileProposalValueResult

    data class IndustryRepresentative(
        val status: CompanyIndustryRepresentativeStatus,
        val industryId: Long?,
        val industryName: String?,
    ) : CompanyProfileProposalValueResult

    data class BasicInformation(
        val basicInformation: CompanyProfileBasicInformationValueResult,
    ) : CompanyProfileProposalValueResult
}

/** API 경계에서 회사 기본정보 변경 전후 값을 감싸는 문자열 값이다. */
data class CompanyProfileBasicInformationValueResult(
    val value: String,
)
