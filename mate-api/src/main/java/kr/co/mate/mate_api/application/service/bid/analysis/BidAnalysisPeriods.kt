package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

private val KOREA = ZoneId.of("Asia/Seoul")

/** 성적과 순위를 모을 수 있는 기간(개월) */
internal val BID_ANALYSIS_MONTHS = setOf(3, 6, 12)

/** 몇 달 전 같은 날의 0시(한국 시각)부터 열린 개찰을 고른다. */
internal fun BidAnalysisPeriodQuery.toFilter(clock: Clock): BidOpeningFilter {
    if (months !in BID_ANALYSIS_MONTHS) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "months는 3, 6, 12 중 하나여야 합니다.")
    val from = LocalDate.now(clock.withZone(KOREA)).minusMonths(months.toLong())
    return BidOpeningFilter(from.atStartOfDay(KOREA).toOffsetDateTime(), bidType)
}

/** 몇 달 전 달의 1일 0시(한국 시각)다. 달마다 견줄 때 첫 달을 중간부터 세지 않게 한다. */
internal fun Clock.startOfMonthBefore(months: Long): OffsetDateTime {
    val firstDay = LocalDate.now(withZone(KOREA)).minusMonths(months).withDayOfMonth(1)
    return firstDay.atStartOfDay(KOREA).toOffsetDateTime()
}

/** 실제로 분석한 개찰의 첫날과 마지막 날이다. 개찰이 없으면 고른 기간을 그대로 쓴다. */
internal fun BidOpeningPeriodReadModel?.toDates(
    filter: BidOpeningFilter,
    clock: Clock,
): Pair<LocalDate, LocalDate> =
    (this?.firstOpenedAt ?: filter.openedFrom).toKoreanDate() to (this?.lastOpenedAt ?: OffsetDateTime.now(clock)).toKoreanDate()

internal fun OffsetDateTime.toKoreanDate(): LocalDate = atZoneSameInstant(KOREA).toLocalDate()

/** 지난 자료를 모두 읽는 일을 하루에 한 번만 하려고 세는 날짜다. 쓰는 사람이 적은 새벽 4시(한국 시각)에 바뀐다. */
internal fun OffsetDateTime.toDailyWorkDate(): LocalDate = minusHours(4).toKoreanDate()
