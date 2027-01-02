package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyCapabilitySummary
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeDisplayStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** active company ADMIN이 확정된 시공능력 profile을 current 또는 과거 시점으로 조회하는 경계다. */
fun interface GetCompanyConstructionCapabilityAssessmentsUseCase {
    /** 회사 권한과 as-of 시점을 검증한 뒤 current industry별 확정값을 반환한다. */
    fun get(command: GetCompanyConstructionCapabilityAssessmentsCommand): CompanyConstructionCapabilityAssessmentsResult
}

/** capability profile 조회의 인증 주체와 선택 시점이다. */
data class GetCompanyConstructionCapabilityAssessmentsCommand(
    val accountId: Long,
    val companyId: Long,
    val asOf: LocalDate?,
)

/** 회사 정보 요약, current industry 그룹, representative 파생값과 매핑되지 않은 관측 수를 담은 조회 결과다. */
data class CompanyConstructionCapabilityAssessmentsResult(
    val asOf: LocalDate?,
    val representativeStatus: CompanyProfileRepresentativeDisplayStatus,
    val representativeAssessmentId: UUID?,
    val summary: CompanyCapabilitySummary,
    val industries: List<CompanyConstructionCapabilityIndustryResult>,
    val unmappedObservationCount: Int,
)

/** 현재 업종 아래 합산하지 않은 capability 세부 공종 목록이다. */
data class CompanyConstructionCapabilityIndustryResult(
    val industryId: Long,
    val industryCode: String,
    val industryName: String,
    val assessments: List<CompanyConstructionCapabilityAssessmentResult>,
)

/** 회사가 확정한 capability 한 항목이며 문자열 표현에서 금액을 숨긴다. */
data class CompanyConstructionCapabilityAssessmentResult(
    val assessmentId: UUID,
    val version: Long,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val snapshotDate: LocalDate?,
    val provenanceType: CompanyProfileValueSource,
) {
    init {
        require(version > 0L) { "Capability version must be positive" }
    }

    override fun toString(): String = "CompanyConstructionCapabilityAssessmentResult(assessmentId=$assessmentId, value=[REDACTED])"
}
