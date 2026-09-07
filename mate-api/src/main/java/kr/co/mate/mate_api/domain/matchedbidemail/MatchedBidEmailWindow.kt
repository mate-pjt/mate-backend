package kr.co.mate.mate_api.domain.matchedbidemail

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** 발송일의 KST08:30을 끝으로 하는 최초 사용자 공개 구간이다. 복구 시각이 구간을 늘리지 않는다. */
data class MatchedBidEmailWindow(
    val deliveryDate: LocalDate,
) {
    val start: Instant =
        deliveryDate
            .minusDays(1)
            .atTime(SEND_TIME)
            .atZone(KOREA)
            .toInstant()
    val end: Instant = deliveryDate.atTime(SEND_TIME).atZone(KOREA).toInstant()
    val expiresAt: Instant =
        deliveryDate
            .plusDays(1)
            .atTime(SEND_TIME)
            .atZone(KOREA)
            .toInstant()

    /**
     * 처음 사용자 공개 기록을 작성한 시각이 이 회차에 속하는지 판단한다.
     * @param firstAvailableAt 원문 게시·수집 시도 시각과 구별되는 최초 공개 기록 시각
     * @return 시작 포함·끝 제외 구간이면 true. 끝 시각과 같으면 다음 회차이므로 false다.
     */
    fun contains(firstAvailableAt: Instant): Boolean = !firstAvailableAt.isBefore(start) && firstAvailableAt.isBefore(end)

    /**
     * 최신 회차에서만 새 외부 발송을 시작할 수 있는지 판단한다.
     * @param now application의 주입 Clock에서 읽은 시작 확인 시각
     * @return 회차 시작 이상·다음08:30 미만이면 true. 미래 회차나 만료 회차는 false다.
     */
    fun canStartAt(now: Instant): Boolean = !now.isBefore(end) && now.isBefore(expiresAt)

    companion object {
        private val KOREA = ZoneId.of("Asia/Seoul")
        private val SEND_TIME = LocalTime.of(8, 30)

        /**
         * 현재까지 도래한 가장 최근08:30 회차 하나를 고른다. 다일 장애도 옛 회차를 열거하지 않는다.
         * @param now application의 주입 Clock에서 얻은 현재 시각
         * @return 08:30 전이면 전날 회차, 08:30부터는 당일 회차
         */
        fun latestAt(now: Instant): MatchedBidEmailWindow {
            val local = now.atZone(KOREA)
            val date = if (local.toLocalTime().isBefore(SEND_TIME)) local.toLocalDate().minusDays(1) else local.toLocalDate()
            return MatchedBidEmailWindow(date)
        }
    }
}
