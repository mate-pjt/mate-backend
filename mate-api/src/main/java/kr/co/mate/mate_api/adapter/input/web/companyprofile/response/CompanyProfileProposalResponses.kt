package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileBasicInformationValueResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalItemResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalPageResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceType
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalTargetResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalValueResult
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

/** proposal 목록의 bounded page 응답이다. */
data class CompanyProfileProposalPageResponse(
    val items: List<CompanyProfileProposalResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
)

/** 실제 aggregate status와 source 및 typed item을 반환하는 proposal 응답이다. */
data class CompanyProfileProposalResponse(
    val proposalId: UUID,
    val status: CompanyProfileProposalStatus,
    @field:Schema(description = "proposal aggregate version", example = "2", minimum = "1")
    val version: Long,
    val source: CompanyProfileProposalSourceResponse,
    val detectedAt: OffsetDateTime,
    val items: List<CompanyProfileProposalItemResponse>,
)

/** proposal의 report snapshot 또는 NARA run 근거를 식별한다. */
data class CompanyProfileProposalSourceResponse(
    val type: CompanyProfileProposalSourceType,
    val snapshotId: UUID?,
    val snapshotDate: LocalDate?,
    val runId: UUID?,
    val documentId: UUID?,
    val documentVersionId: UUID?,
    val versionNumber: Int?,
    val issueDate: LocalDate?,
)

/** item version과 target 최신 상태를 함께 노출하는 응답이다. */
data class CompanyProfileProposalItemResponse(
    val itemId: UUID,
    @field:Schema(description = "결정 request expectedVersion과 비교하는 proposal item version", example = "1", minimum = "1")
    val version: Long,
    val fieldType: CompanyProfileProposalFieldType,
    val industryItemType: CompanyProfileIndustryProposalItemType?,
    val action: CompanyProfileChangeAction,
    val status: CompanyProfileProposalItemStatus,
    val target: CompanyProfileProposalTargetResponse,
    val beforeValue: CompanyProfileProposalValueResponse?,
    val afterValue: CompanyProfileProposalValueResponse?,
    @field:Schema(description = "조회 시점의 최신 target version. target row가 없으면 0", example = "3", minimum = "0")
    val currentTargetVersion: Long,
    val currentValue: CompanyProfileProposalValueResponse?,
    val decidedAt: OffsetDateTime?,
) {
    override fun toString(): String =
        "CompanyProfileProposalItemResponse(itemId=$itemId, version=$version, fieldType=$fieldType, status=$status, values=[REDACTED])"
}

/** family별 proposal target 정보를 구분한다. */
sealed interface CompanyProfileProposalTargetResponse {
    data class Capability(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
        val assessmentSubjectName: String,
    ) : CompanyProfileProposalTargetResponse

    data class Certification(
        val type: ProcurementCompanyCertificationType,
    ) : CompanyProfileProposalTargetResponse

    data class IndustryMembership(
        val industryId: Long,
        val industryCode: String,
        val industryName: String,
    ) : CompanyProfileProposalTargetResponse

    data object IndustryRepresentative : CompanyProfileProposalTargetResponse

    data class BasicInformation(
        val basicField: CompanyProfileBasicInformationField,
    ) : CompanyProfileProposalTargetResponse
}

/** before/after/current의 family별 typed 값을 구분한다. */
sealed interface CompanyProfileProposalValueResponse {
    data class Capability(
        @field:Schema(description = "외부 proposal의 시공능력평가액. 정수 원 단위", example = "1500000000")
        val amountKrw: BigDecimal,
        @field:Schema(description = "외부 관측 대표면허 값", nullable = true)
        val representativeLicense: Boolean?,
        @field:Schema(description = "현재 확정 평가연도이며 report 관측값이 아님", nullable = true)
        val assessmentYear: Int?,
    ) : CompanyProfileProposalValueResponse {
        override fun toString(): String = "Capability(values=[REDACTED])"
    }

    data class Certification(
        val status: CompanyProfileCertificationStatus,
    ) : CompanyProfileProposalValueResponse

    data class IndustryMembership(
        val present: Boolean,
    ) : CompanyProfileProposalValueResponse

    data class IndustryRepresentative(
        val status: CompanyIndustryRepresentativeStatus,
        val industryId: Long?,
        val industryName: String?,
    ) : CompanyProfileProposalValueResponse

    data class BasicInformation(
        val basicInformation: CompanyProfileBasicInformationValueResponse,
    ) : CompanyProfileProposalValueResponse
}

/** HTTP 응답에서 회사 기본정보 변경 전후 문자열을 감싸는 값이다. */
data class CompanyProfileBasicInformationValueResponse(
    val value: String,
)

/** 결정 성공 또는 409 conflict의 최신 proposal 상태를 동일 shape으로 반환한다. */
data class CompanyProfileProposalDecisionResponse(
    @field:Schema(description = "409인 경우 typed conflict reason. 성공이면 null", nullable = true)
    val conflictReason: CompanyProfileProposalConflictReason?,
    val proposal: CompanyProfileProposalResponse,
)

/** application page 결과를 HTTP 응답으로 변환한다. */
fun CompanyProfileChangeProposalPageResult.toProposalResponse(): CompanyProfileProposalPageResponse =
    CompanyProfileProposalPageResponse(
        items.map(CompanyProfileChangeProposalResult::toProposalResponse),
        page,
        size,
        totalElements,
        totalPages,
    )

/** application proposal 결과를 HTTP 응답으로 변환한다. */
fun CompanyProfileChangeProposalResult.toProposalResponse(): CompanyProfileProposalResponse =
    CompanyProfileProposalResponse(
        proposalId,
        status,
        version,
        source.toResponse(),
        detectedAt,
        items.map(CompanyProfileChangeProposalItemResult::toResponse),
    )

private fun CompanyProfileProposalSourceResult.toResponse() =
    CompanyProfileProposalSourceResponse(
        type,
        snapshotId,
        snapshotDate,
        runId,
        documentId,
        documentVersionId,
        versionNumber,
        issueDate,
    )

private fun CompanyProfileChangeProposalItemResult.toResponse() =
    CompanyProfileProposalItemResponse(
        itemId,
        version,
        fieldType,
        industryItemType,
        action,
        status,
        target.toResponse(),
        beforeValue?.toResponse(),
        afterValue?.toResponse(),
        currentTargetVersion,
        currentValue?.toResponse(),
        decidedAt,
    )

private fun CompanyProfileProposalTargetResult.toResponse(): CompanyProfileProposalTargetResponse =
    when (this) {
        is CompanyProfileProposalTargetResult.Capability ->
            CompanyProfileProposalTargetResponse.Capability(industryId, industryCode, industryName, assessmentSubjectName)
        is CompanyProfileProposalTargetResult.Certification -> CompanyProfileProposalTargetResponse.Certification(type)
        is CompanyProfileProposalTargetResult.IndustryMembership ->
            CompanyProfileProposalTargetResponse.IndustryMembership(industryId, industryCode, industryName)
        CompanyProfileProposalTargetResult.IndustryRepresentative -> CompanyProfileProposalTargetResponse.IndustryRepresentative
        is CompanyProfileProposalTargetResult.BasicInformation -> CompanyProfileProposalTargetResponse.BasicInformation(basicField)
    }

private fun CompanyProfileProposalValueResult.toResponse(): CompanyProfileProposalValueResponse =
    when (this) {
        is CompanyProfileProposalValueResult.Capability ->
            CompanyProfileProposalValueResponse.Capability(amountKrw, representativeLicense, assessmentYear)
        is CompanyProfileProposalValueResult.Certification -> CompanyProfileProposalValueResponse.Certification(status)
        is CompanyProfileProposalValueResult.IndustryMembership -> CompanyProfileProposalValueResponse.IndustryMembership(present)
        is CompanyProfileProposalValueResult.IndustryRepresentative ->
            CompanyProfileProposalValueResponse.IndustryRepresentative(status, industryId, industryName)
        is CompanyProfileProposalValueResult.BasicInformation ->
            CompanyProfileProposalValueResponse.BasicInformation(basicInformation.toResponse())
    }

private fun CompanyProfileBasicInformationValueResult.toResponse() = CompanyProfileBasicInformationValueResponse(value)
