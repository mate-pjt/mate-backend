package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileDataStatusesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformancesResult
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeDisplayStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** current industry별 capability와 representative 파생 표시를 담는 공개 응답이다. */
data class CompanyConstructionCapabilityAssessmentsResponse(
    @field:Schema(description = "조회 기준일. null이면 current", example = "2026-02-20", nullable = true)
    val asOf: LocalDate?,
    @field:Schema(description = "대표 평가 파생 상태", example = "SELECTED")
    val representativeStatus: CompanyProfileRepresentativeDisplayStatus,
    @field:Schema(description = "대표 평가 항목 ID. NONE 또는 UNDETERMINED면 null", nullable = true)
    val representativeAssessmentId: UUID?,
    @field:Schema(description = "회사 정보 카드에 보여 줄 시공능력평가액과 대표면허. 가입 화면과 같은 기준으로 하나를 고른다.")
    val summary: CompanyConstructionCapabilitySummaryResponse,
    val industries: List<CompanyConstructionCapabilityIndustryResponse>,
    val unmappedObservationCount: Int,
)

/** 대표면허 금액을 우선해 고른 회사 단위 요약이며 문자열 표현에서 금액을 숨긴다. */
data class CompanyConstructionCapabilitySummaryResponse(
    @field:Schema(description = "대표면허의 금액. 없으면 가장 큰 금액, 금액이 하나도 없으면 null. 정수 원 단위", example = "1500000000", nullable = true)
    val amountKrw: BigDecimal?,
    @field:Schema(description = "고른 금액의 평가연도. report 관측에는 없을 수 있음", example = "2025", nullable = true)
    val assessmentYear: Int?,
    @field:Schema(description = "회사의 대표면허 보유 여부. 금액이나 업종이 확인되지 않은 보고서 대표면허도 YES", example = "YES")
    val representativeLicenseStatus: SignupCompanyEvidenceStatus,
) {
    override fun toString(): String =
        "CompanyConstructionCapabilitySummaryResponse(representativeLicenseStatus=$representativeLicenseStatus, value=[REDACTED])"
}

/** capability가 표시되는 현재 업종 그룹이다. */
data class CompanyConstructionCapabilityIndustryResponse(
    val industryId: Long,
    val industryCode: String,
    val industryName: String,
    val assessments: List<CompanyConstructionCapabilityAssessmentResponse>,
)

/** 합산하지 않은 capability 세부 공종이며 문자열 표현에서 금액을 숨긴다. */
data class CompanyConstructionCapabilityAssessmentResponse(
    val assessmentId: UUID,
    @field:Schema(description = "수기 PATCH optimistic version", example = "3", minimum = "1")
    val version: Long,
    val assessmentSubjectName: String,
    @field:Schema(description = "합산하지 않은 세부 공종 시공능력평가액. 정수 원 단위", example = "1500000000")
    val amountKrw: BigDecimal,
    @field:Schema(description = "평가연도. report 관측에는 없을 수 있음", example = "2025", nullable = true)
    val assessmentYear: Int?,
    @field:Schema(description = "해당 세부 항목의 대표면허 관측값", nullable = true)
    val representativeLicense: Boolean?,
    val snapshotDate: LocalDate?,
    val provenanceType: CompanyProfileValueSource,
) {
    override fun toString(): String = "CompanyConstructionCapabilityAssessmentResponse(assessmentId=$assessmentId, value=[REDACTED])"
}

/** 고정된 세 public certification 상태를 담는 공개 응답이다. */
data class CompanyPublicCertificationsResponse(
    val items: List<CompanyPublicCertificationResponse>,
)

/** row 부재와 관측 UNKNOWN을 nullable provenance로 구분하는 공개 certification이다. */
data class CompanyPublicCertificationResponse(
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    @field:Schema(description = "수기 PATCH optimistic version. 저장 row가 없으면 0", example = "0", minimum = "0")
    val version: Long,
    @field:Schema(description = "값의 확정 source. 저장 row가 없으면 null", nullable = true)
    val source: CompanyProfileValueSource?,
    @field:Schema(description = "외부 snapshot 관측일. row 부재 또는 manual이면 null", nullable = true)
    val snapshotDate: LocalDate?,
    @field:Schema(description = "관리자 확정 시각. 미확정이면 null", nullable = true)
    val confirmedAt: OffsetDateTime?,
)

/** 적용된 연도 범위와 저장된 SUCCESS 공사실적을 담는 공개 응답이다. */
data class CompanyPublicProcurementPerformancesResponse(
    @field:Schema(description = "적용된 시작연도", example = "2021")
    val fromYear: Int,
    @field:Schema(description = "적용된 종료연도", example = "2026")
    val toYear: Int,
    val items: List<CompanyPublicProcurementPerformanceResponse>,
)

/** 한 연도의 공사실적이며 문자열 표현에서 수치와 원천명을 숨긴다. */
data class CompanyPublicProcurementPerformanceResponse(
    val basisYear: Int,
    val periodType: PublicProcurementPerformancePeriodType,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    @field:Schema(description = "공사실적 건수", example = "12")
    val constructionContractCount: BigDecimal,
    @field:Schema(description = "공사실적 금액. 정수 원 단위", example = "9500000000")
    val constructionContractAmountKrw: BigDecimal,
    val linkSystemName: String,
    val observedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "CompanyPublicProcurementPerformanceResponse(basisYear=$basisYear, periodType=$periodType, values=[REDACTED])"
}

/** application capability result를 transport DTO로 변환한다. */
fun CompanyConstructionCapabilityAssessmentsResult.toResponse(): CompanyConstructionCapabilityAssessmentsResponse =
    CompanyConstructionCapabilityAssessmentsResponse(
        asOf = asOf,
        representativeStatus = representativeStatus,
        representativeAssessmentId = representativeAssessmentId,
        summary =
            CompanyConstructionCapabilitySummaryResponse(
                summary.amountKrw,
                summary.assessmentYear,
                summary.representativeLicenseStatus,
            ),
        industries =
            industries.map { industry ->
                CompanyConstructionCapabilityIndustryResponse(
                    industry.industryId,
                    industry.industryCode,
                    industry.industryName,
                    industry.assessments.map(CompanyConstructionCapabilityAssessmentResult::toResponse),
                )
            },
        unmappedObservationCount = unmappedObservationCount,
    )

private fun CompanyConstructionCapabilityAssessmentResult.toResponse(): CompanyConstructionCapabilityAssessmentResponse =
    CompanyConstructionCapabilityAssessmentResponse(
        assessmentId,
        version,
        assessmentSubjectName,
        amountKrw,
        assessmentYear,
        representativeLicense,
        snapshotDate,
        provenanceType,
    )

/** application certification result를 transport DTO로 변환한다. */
fun CompanyPublicCertificationsResult.toResponse(): CompanyPublicCertificationsResponse =
    CompanyPublicCertificationsResponse(
        items.map { CompanyPublicCertificationResponse(it.type, it.status, it.version, it.source, it.snapshotDate, it.confirmedAt) },
    )

/** application performance result를 transport DTO로 변환한다. */
fun CompanyPublicProcurementPerformancesResult.toResponse(): CompanyPublicProcurementPerformancesResponse =
    CompanyPublicProcurementPerformancesResponse(
        fromYear,
        toYear,
        items.map(CompanyPublicProcurementPerformanceResult::toResponse),
    )

private fun CompanyPublicProcurementPerformanceResult.toResponse(): CompanyPublicProcurementPerformanceResponse =
    CompanyPublicProcurementPerformanceResponse(
        basisYear,
        periodType,
        periodStart,
        periodEnd,
        constructionContractCount,
        constructionContractAmountKrw,
        linkSystemName,
        observedAt,
    )

/** 회사 정보 화면의 세 묶음 옆에 표시할 자료 최신 상태 응답이다. */
data class CompanyProfileDataStatusesResponse(
    @field:Schema(description = "시공능력평가 묶음 상태", example = "COLLECTING")
    val constructionCapability: CompanyProfileDataStatus,
    @field:Schema(description = "공공 인증 묶음 상태", example = "NEW_DATA_PENDING")
    val publicCertification: CompanyProfileDataStatus,
    @field:Schema(description = "공공조달 공사실적 묶음 상태", example = "NO_DATA_THIS_YEAR")
    val publicProcurementPerformance: CompanyProfileDataStatus,
)

/** application 자료 최신 상태 result를 transport DTO로 변환한다. */
fun CompanyProfileDataStatusesResult.toResponse(): CompanyProfileDataStatusesResponse =
    CompanyProfileDataStatusesResponse(constructionCapability, publicCertification, publicProcurementPerformance)
