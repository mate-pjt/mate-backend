package kr.co.mate.mate_api.domain.companyprofile.query

/** 공공조달 공사실적의 optional 연도 입력을 bounded inclusive 범위로 확정한다. */
object PublicProcurementPerformanceQueryPolicy {
    const val DEFAULT_YEAR_COUNT = 6
    const val MAX_YEAR_COUNT = 10

    /** 생략된 범위를 6년으로 보완하고 현재연도 이내 최대 10년인지 검증한다. */
    fun resolve(
        fromYear: Int?,
        toYear: Int?,
        currentYear: Int,
    ): PublicProcurementPerformanceYearRange? {
        val resolvedTo = toYear ?: currentYear
        val resolvedFrom = fromYear ?: resolvedTo - (DEFAULT_YEAR_COUNT - 1)
        val count = resolvedTo.toLong() - resolvedFrom.toLong() + 1L
        if (resolvedFrom !in MIN_YEAR..currentYear || resolvedTo !in MIN_YEAR..currentYear) return null
        if (resolvedFrom > resolvedTo || count !in 1L..MAX_YEAR_COUNT.toLong()) return null
        return PublicProcurementPerformanceYearRange(resolvedFrom, resolvedTo)
    }

    private const val MIN_YEAR = 1900
}

/** 검증된 inclusive 공사실적 조회 연도 범위다. */
data class PublicProcurementPerformanceYearRange(
    val fromYear: Int,
    val toYear: Int,
)
