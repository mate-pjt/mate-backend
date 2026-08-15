package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import java.time.OffsetDateTime
import java.time.YearMonth

/** 공식 공공조달통계 operation을 한 기간씩 bounded 조회하는 외부 연동 경계다. */
fun interface PublicProcurementStatisticsPort {
    /** exact 업체번호와 시작·종료 월로 공사실적 합계를 조회한다. */
    fun findConstructionPerformance(query: PublicProcurementPerformanceQuery): PublicProcurementPerformanceResult
}

/** cache miss period에만 공식 TPS permit을 제공하는 외부 호출 속도 경계다. */
fun interface PublicProcurementStatisticsPermitPort {
    /** bounded permit을 하나 획득한다. */
    fun acquire()
}

/** 로그에 업체번호를 노출하지 않는 한 기간 공식 조회 조건이다. */
class PublicProcurementPerformanceQuery(
    val businessNumber: CompanyProfileEnrichmentTargetBusinessNumber,
    val periodStart: YearMonth,
    val periodEnd: YearMonth,
) {
    init {
        require(!periodEnd.isBefore(periodStart)) { "Public procurement performance query range is invalid" }
    }

    override fun toString(): String =
        "PublicProcurementPerformanceQuery(businessNumber=[REDACTED], periodStart=$periodStart, periodEnd=$periodEnd)"
}

/** 공식 응답을 원문 없이 exact 결과와 안전한 실패 분류로 축약한다. */
sealed interface PublicProcurementPerformanceResult {
    val checkedAt: OffsetDateTime

    /** exact 식별자와 전체 연계시스템 합계를 검증한 성공 결과다. */
    class Found(
        override val checkedAt: OffsetDateTime,
        val value: PublicProcurementPerformanceValue,
    ) : PublicProcurementPerformanceResult {
        override fun toString(): String = "PublicProcurementPerformanceResult.Found(checkedAt=$checkedAt, value=[REDACTED])"
    }

    /** 공식 응답에 해당 기간 자료가 없는 정상 결과다. */
    data class NoData(
        override val checkedAt: OffsetDateTime,
    ) : PublicProcurementPerformanceResult

    /** 응답 업체번호가 exact 요청값과 다른 terminal 결과다. */
    data class IdentityMismatch(
        override val checkedAt: OffsetDateTime,
    ) : PublicProcurementPerformanceResult

    /** 원문 메시지 없이 재시도 여부가 고정된 provider 실패다. */
    data class ProviderFailure(
        override val checkedAt: OffsetDateTime,
        val category: PublicProcurementStatisticsFailureCategory,
    ) : PublicProcurementPerformanceResult
}

/** 공식 오류·HTTP·bounds 실패를 step retry 계약으로 변환하는 안전한 분류다. */
enum class PublicProcurementStatisticsFailureCategory(
    val retryable: Boolean,
) {
    TRANSIENT_UNAVAILABLE(true),
    TRANSIENT_RATE_LIMITED(true),
    PERMANENT_CONFIGURATION(false),
    PERMANENT_RESPONSE(false),
    BOUNDS_EXCEEDED(false),
}
