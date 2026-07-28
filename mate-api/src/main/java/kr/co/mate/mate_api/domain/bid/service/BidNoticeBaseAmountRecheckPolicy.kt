package kr.co.mate.mate_api.domain.bid.service

import java.time.OffsetDateTime
import java.time.ZoneId

/** 서울 달력 날짜를 기준으로 기초금액과 A의 다음 재확인 시각을 결정한다. */
object BidNoticeBaseAmountRecheckPolicy {
    private val seoulZone = ZoneId.of("Asia/Seoul")

    fun isExpired(
        currentAt: OffsetDateTime,
        bidEndAt: OffsetDateTime,
    ): Boolean =
        currentAt
            .atZoneSameInstant(seoulZone)
            .toLocalDate()
            .isAfter(lastCheckDate(bidEndAt))

    fun nextSchedule(
        checkedAt: OffsetDateTime,
        bidEndAt: OffsetDateTime,
    ): BidNoticeBaseAmountRecheckSchedule {
        val checked = checkedAt.atZoneSameInstant(seoulZone)
        val bidEnd = bidEndAt.atZoneSameInstant(seoulZone)
        val lastCheckDate = lastCheckDate(bidEndAt)
        if (!checked.toLocalDate().isBefore(lastCheckDate)) {
            return BidNoticeBaseAmountRecheckSchedule.Exhausted
        }

        val next =
            if (checked.toInstant().isBefore(bidEnd.toInstant())) {
                val tenMinutesLater = checked.plusMinutes(10)
                if (tenMinutesLater.toInstant().isBefore(bidEnd.toInstant())) {
                    tenMinutesLater
                } else {
                    bidEnd.plusDays(1)
                }
            } else {
                checked.plusDays(1)
            }
        return BidNoticeBaseAmountRecheckSchedule.Next(next.toOffsetDateTime())
    }

    private fun lastCheckDate(bidEndAt: OffsetDateTime) =
        bidEndAt
            .atZoneSameInstant(seoulZone)
            .toLocalDate()
            .plusDays(RECHECK_GRACE_DAYS)

    private const val RECHECK_GRACE_DAYS = 30L
}

sealed interface BidNoticeBaseAmountRecheckSchedule {
    data class Next(
        val nextCheckAt: OffsetDateTime,
    ) : BidNoticeBaseAmountRecheckSchedule

    data object Exhausted : BidNoticeBaseAmountRecheckSchedule
}
