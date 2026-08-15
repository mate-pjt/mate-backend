package kr.co.mate.mate_api.domain.companyprofile.statistics

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId

/** run 생성 월 고정, 여섯 기간 구성과 period-to-step 집계를 소유한다. */
object PublicProcurementPerformancePolicy {
    const val PERIOD_COUNT = 6
    const val RETRY_EXHAUSTED_CATEGORY = "PUBLIC_STATS_RETRY_EXHAUSTED"
    const val IDENTITY_MISMATCH_CATEGORY = "PUBLIC_STATS_IDENTITY_MISMATCH"
    const val PERMANENT_FAILURE_CATEGORY = "PUBLIC_STATS_PERMANENT_FAILURE"
    const val TRANSIENT_FAILURE_CATEGORY = "PUBLIC_STATS_TRANSIENT_FAILURE"
    val SEOUL_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    /** persisted run.createdAt을 서울 월 경계로 변환하여 YTD 한 건과 직전 완료연도 다섯 건을 만든다. */
    fun periods(createdAt: OffsetDateTime): List<PublicProcurementPerformancePeriod> {
        val basisMonth = YearMonth.from(createdAt.atZoneSameInstant(SEOUL_ZONE))
        val current =
            PublicProcurementPerformancePeriod(
                ordinal = 0,
                basisYear = basisMonth.year,
                type = PublicProcurementPerformancePeriodType.CURRENT_YTD,
                start = LocalDate.of(basisMonth.year, 1, 1),
                end = basisMonth.atEndOfMonth(),
            )
        return listOf(current) +
            (1..5).map { ordinal ->
                val year = basisMonth.year - ordinal
                PublicProcurementPerformancePeriod(
                    ordinal = ordinal,
                    basisYear = year,
                    type = PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
                    start = LocalDate.of(year, 1, 1),
                    end = LocalDate.of(year, 12, 31),
                )
            }
    }

    /** 여섯 durable period 상태를 공통 step 결과로 집계하고 attempt 4 변환 대상을 함께 반환한다. */
    fun aggregate(
        statuses: List<PublicProcurementPerformancePeriodStatus>,
        attemptCount: Int,
    ): PublicProcurementPerformanceAggregation {
        require(statuses.size == PERIOD_COUNT) { "Public procurement performance requires exactly six period results" }
        require(attemptCount in 1..4) { "Public procurement performance attempt is out of range" }
        val exhaustedOrdinals =
            if (attemptCount == 4) {
                statuses.mapIndexedNotNull { index, status ->
                    index.takeIf {
                        status == PublicProcurementPerformancePeriodStatus.PENDING ||
                            status == PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE
                    }
                }
            } else {
                emptyList()
            }
        val effectiveStatuses =
            statuses.mapIndexed { index, status ->
                if (index in exhaustedOrdinals) PublicProcurementPerformancePeriodStatus.PERMANENT_FAILURE else status
            }
        return when {
            PublicProcurementPerformancePeriodStatus.IDENTITY_MISMATCH in effectiveStatuses ->
                PublicProcurementPerformanceAggregation(
                    CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                    IDENTITY_MISMATCH_CATEGORY,
                    exhaustedOrdinals,
                )

            effectiveStatuses.any {
                it == PublicProcurementPerformancePeriodStatus.PENDING ||
                    it == PublicProcurementPerformancePeriodStatus.TRANSIENT_FAILURE
            } ->
                PublicProcurementPerformanceAggregation(
                    CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                    TRANSIENT_FAILURE_CATEGORY,
                    exhaustedOrdinals,
                )

            PublicProcurementPerformancePeriodStatus.PERMANENT_FAILURE in effectiveStatuses ->
                PublicProcurementPerformanceAggregation(
                    CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                    if (exhaustedOrdinals.isEmpty()) PERMANENT_FAILURE_CATEGORY else RETRY_EXHAUSTED_CATEGORY,
                    exhaustedOrdinals,
                )

            PublicProcurementPerformancePeriodStatus.SUCCESS in effectiveStatuses ->
                PublicProcurementPerformanceAggregation(CompanyProfileEnrichmentStepStatus.SUCCESS, null, emptyList())

            else -> PublicProcurementPerformanceAggregation(CompanyProfileEnrichmentStepStatus.NO_DATA, null, emptyList())
        }
    }
}

/** 집계된 step 상태와 attempt 4에서 영구 실패로 닫을 period ordinal이다. */
data class PublicProcurementPerformanceAggregation(
    val status: CompanyProfileEnrichmentStepStatus,
    val failureCategory: String?,
    val retryExhaustedOrdinals: List<Int>,
)
