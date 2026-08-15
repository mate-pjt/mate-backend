package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 회사가 소유한 SUCCESS 공공조달 공사실적 관측을 연도별 최신 한 건으로 읽는 경계다. */
fun interface CompanyPublicProcurementPerformanceReadPort {
    /** 현재연도는 YTD, 과거연도는 완료연도 관측만 최대 limit까지 반환한다. */
    fun findLatestByYear(query: CompanyPublicProcurementPerformanceReadQuery): List<CompanyPublicProcurementPerformanceReadModel>
}

/** 공사실적 SQL의 회사·현재연도·조회범위·bound다. */
data class CompanyPublicProcurementPerformanceReadQuery(
    val companyId: Long,
    val currentYear: Int,
    val fromYear: Int,
    val toYear: Int,
    val limit: Int,
)

/** SUCCESS result와 exact period로 연결된 공사실적 관측 한 건이다. */
data class CompanyPublicProcurementPerformanceReadModel(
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
        "CompanyPublicProcurementPerformanceReadModel(basisYear=$basisYear, periodType=$periodType, values=[REDACTED])"
}
