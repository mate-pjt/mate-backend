package kr.co.mate.mate_api.domain.notification

import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 야간 수신에 동의하지 않은 계정의 실시간 알림을 언제까지 숨길지 정하는 규칙이다.
 *
 * 한국 시각 21:00(포함)부터 다음 날 09:00(제외) 사이에 생긴 알림은 바로 다음 09:00에 보이게 한다.
 * 09:00 정각은 이미 낮이므로 보류하지 않는다. 마감 알림은 정해진 시각에 받아야 하므로 이 규칙을 적용하지 않는다.
 */
object NightAlertHoldPolicy {
    private val KOREA = ZoneId.of("Asia/Seoul")
    private val NIGHT_START = LocalTime.of(21, 0)
    private val DAY_START = LocalTime.of(9, 0)

    /**
     * 알림 생성 시각이 야간이면 미동의 계정에게 보이기 시작할 시각을 계산한다.
     *
     * @param createdAt 서버 Clock에서 얻은 알림 생성 시각. offset과 무관하게 한국 시각으로 판단한다.
     * @return 야간이면 바로 다음 09:00 KST, 낮이면 null(보류하지 않음)
     */
    fun holdUntil(createdAt: OffsetDateTime): OffsetDateTime? {
        val local = createdAt.atZoneSameInstant(KOREA)
        val time = local.toLocalTime()
        val releaseDate =
            when {
                time >= NIGHT_START -> local.toLocalDate().plusDays(1)
                time < DAY_START -> local.toLocalDate()
                else -> return null
            }
        return releaseDate.atTime(DAY_START).atZone(KOREA).toOffsetDateTime()
    }
}
