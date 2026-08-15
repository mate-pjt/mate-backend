package kr.co.mate.mate_api.domain.companyprofile.statistics

import java.math.BigInteger
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/** 공공조달 공사실적을 현재연도 누적과 완료연도로 구분하는 기간 종류다. */
enum class PublicProcurementPerformancePeriodType {
    CURRENT_YTD,
    COMPLETED_YEAR,
}

/** 한 기간의 외부 조회와 재시도 진행 상태다. */
enum class PublicProcurementPerformancePeriodStatus {
    PENDING,
    SUCCESS,
    NO_DATA,
    IDENTITY_MISMATCH,
    TRANSIENT_FAILURE,
    PERMANENT_FAILURE,
}

/** 현재 run이 성공 observation을 직접 조회했는지 완료연도 cache에서 재사용했는지 구분한다. */
enum class PublicProcurementPerformanceAcquisitionMode {
    FRESH,
    REUSED_COMPLETED_YEAR,
}

/** run 생성 월로 고정한 여섯 조회 기간 중 하나다. */
data class PublicProcurementPerformancePeriod(
    val ordinal: Int,
    val basisYear: Int,
    val type: PublicProcurementPerformancePeriodType,
    val start: LocalDate,
    val end: LocalDate,
) {
    init {
        require(ordinal in 0..5) { "Public procurement performance period ordinal is out of range" }
        require(basisYear in 1900..9999) { "Public procurement performance basis year is out of range" }
        require(start.year == basisYear && end.year == basisYear && start <= end) {
            "Public procurement performance period range is invalid"
        }
        require(start.isEqual(LocalDate.of(basisYear, 1, 1))) {
            "Public procurement performance period must start on January 1"
        }
        when (ordinal) {
            0 ->
                require(
                    type == PublicProcurementPerformancePeriodType.CURRENT_YTD &&
                        end.isEqual(YearMonth.from(end).atEndOfMonth()),
                ) { "Public procurement performance current period shape is invalid" }

            else ->
                require(
                    type == PublicProcurementPerformancePeriodType.COMPLETED_YEAR &&
                        end.isEqual(LocalDate.of(basisYear, 12, 31)),
                ) { "Public procurement performance completed period shape is invalid" }
        }
    }
}

/** 공식 응답에서 검증을 마친 공사실적 정수 값이며 문자열 표현에는 값을 노출하지 않는다. */
class PublicProcurementPerformanceValue(
    val linkSystemName: String,
    val constructionContractCount: BigInteger,
    val constructionContractAmount: BigInteger,
    val observedAt: OffsetDateTime,
) {
    init {
        require(linkSystemName.length in 1..200 && linkSystemName.none(Char::isISOControl)) {
            "Public procurement performance link system name is invalid"
        }
        require(constructionContractCount.signum() >= 0 && constructionContractCount.toString().length <= 25) {
            "Public procurement performance count is out of range"
        }
        require(constructionContractAmount.signum() >= 0 && constructionContractAmount.toString().length <= 30) {
            "Public procurement performance amount is out of range"
        }
    }

    override fun toString(): String =
        "PublicProcurementPerformanceValue(linkSystemName=[REDACTED], values=[REDACTED], observedAt=$observedAt)"
}
