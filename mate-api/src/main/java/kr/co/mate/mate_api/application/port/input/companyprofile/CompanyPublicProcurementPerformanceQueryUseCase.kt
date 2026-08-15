package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** active company ADMIN이 저장된 공공조달 공사실적 관측만 연도 범위로 조회하는 경계다. */
fun interface GetCompanyPublicProcurementPerformancesUseCase {
    /** 외부 재수집 없이 회사 소유 SUCCESS 관측의 연도별 최신값을 반환한다. */
    fun get(command: GetCompanyPublicProcurementPerformancesCommand): CompanyPublicProcurementPerformancesResult
}

/** 공공조달 공사실적 조회의 인증 주체와 optional 연도 범위다. */
data class GetCompanyPublicProcurementPerformancesCommand(
    val accountId: Long,
    val companyId: Long,
    val fromYear: Int?,
    val toYear: Int?,
)

/** 검증 후 적용된 연도 범위와 저장 관측 목록이다. */
data class CompanyPublicProcurementPerformancesResult(
    val fromYear: Int,
    val toYear: Int,
    val items: List<CompanyPublicProcurementPerformanceResult>,
)

/** 한 연도의 최신 SUCCESS 공사실적이며 문자열 표현에서 수치와 원천명을 숨긴다. */
data class CompanyPublicProcurementPerformanceResult(
    val basisYear: Int,
    val periodType: PublicProcurementPerformancePeriodType,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val constructionContractCount: BigDecimal,
    val constructionContractAmountKrw: BigDecimal,
    val linkSystemName: String,
    val observedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "CompanyPublicProcurementPerformanceResult(basisYear=$basisYear, periodType=$periodType, values=[REDACTED])"
}
