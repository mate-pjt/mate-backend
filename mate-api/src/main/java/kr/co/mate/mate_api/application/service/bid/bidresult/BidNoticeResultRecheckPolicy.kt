package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.global.config.properties.BidNoticeResultRecheckProperties
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.OffsetDateTime

/** 기준 개찰시각에 고정된 재확인 slot을 계산해 실행 지연에 따른 일정 drift를 막는다. */
@Component
class BidNoticeResultRecheckPolicy(
    private val properties: BidNoticeResultRecheckProperties,
) {
    fun initialOpeningSchedule(
        plannedOpenAt: OffsetDateTime,
        currentAt: OffsetDateTime,
    ): BidNoticeResultRecheckSchedule = selectInitial(openingSlots(plannedOpenAt), currentAt)

    fun nextOpeningSchedule(
        plannedOpenAt: OffsetDateTime,
        currentAt: OffsetDateTime,
    ): BidNoticeResultRecheckSchedule = selectNext(openingSlots(plannedOpenAt), currentAt)

    fun nextAwardSchedule(
        actualOpenAt: OffsetDateTime,
        currentAt: OffsetDateTime,
    ): BidNoticeResultRecheckSchedule = selectNext(awardSlots(actualOpenAt), currentAt)

    private fun selectInitial(
        slots: List<OffsetDateTime>,
        currentAt: OffsetDateTime,
    ): BidNoticeResultRecheckSchedule {
        val first = slots.first()
        if (currentAt.isBefore(first)) return BidNoticeResultRecheckSchedule.Active(first)
        if (currentAt.isAfter(slots.last())) return BidNoticeResultRecheckSchedule.Exhausted
        val latestDue = slots.lastOrNull { !it.isAfter(currentAt) }
        return latestDue?.let(BidNoticeResultRecheckSchedule::Active) ?: BidNoticeResultRecheckSchedule.Exhausted
    }

    private fun selectNext(
        slots: List<OffsetDateTime>,
        currentAt: OffsetDateTime,
    ): BidNoticeResultRecheckSchedule =
        slots.firstOrNull { it.isAfter(currentAt) }?.let(BidNoticeResultRecheckSchedule::Active)
            ?: BidNoticeResultRecheckSchedule.Exhausted

    private fun openingSlots(base: OffsetDateTime): List<OffsetDateTime> =
        buildList {
            addRange(base.plus(properties.openingInitialDelay), base.plus(properties.openingFastUntil), properties.openingFastInterval)
            addRange(
                base.plus(properties.openingFastUntil).plus(properties.openingHourlyInterval),
                base.plus(properties.openingHourlyUntil),
                properties.openingHourlyInterval,
            )
            addRange(
                base.plus(properties.openingHourlyUntil).plus(properties.openingSixHourlyInterval),
                base.plus(properties.openingSixHourlyUntil),
                properties.openingSixHourlyInterval,
            )
            addRange(
                base.plus(properties.openingSixHourlyUntil).plus(properties.openingDailyInterval),
                base.plus(properties.openingDailyUntil),
                properties.openingDailyInterval,
            )
        }.distinct().sorted()

    private fun awardSlots(base: OffsetDateTime): List<OffsetDateTime> =
        buildList {
            addRange(
                base.plus(properties.awardInitialDelay),
                base.plus(properties.awardExhaustAfter),
                properties.awardInterval,
            )
        }

    private fun MutableList<OffsetDateTime>.addRange(
        first: OffsetDateTime,
        last: OffsetDateTime,
        interval: Duration,
    ) {
        var current = first
        while (!current.isAfter(last)) {
            add(current)
            current = current.plus(interval)
        }
    }
}

sealed interface BidNoticeResultRecheckSchedule {
    data class Active(
        val nextCheckAt: OffsetDateTime,
    ) : BidNoticeResultRecheckSchedule

    data object Exhausted : BidNoticeResultRecheckSchedule
}
