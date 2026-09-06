package kr.co.mate.mate_api.domain.biddeadlinereminder

import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 표시값과 환산 분을 함께 보관한다. 둘 다 양의 Int32 범위여야 DB와 API에서 같은 간격을 표현한다. */
class BidDeadlineReminderInterval private constructor(
    val value: Int,
    val unit: BidDeadlineReminderUnit,
    val offsetMinutes: Int,
) {
    companion object {
        /**
         * 입력을 검증하고 분으로 환산한다. 1일과 24시간은 표시가 달라도 같은 환산 간격이다.
         * @param value 관리자가 입력한 양의 정수. 입력과 환산 분 모두 Int32 범위여야 한다.
         * @param unit 입력값에 적용할 고정 길이 시간 단위
         * @return 유효한 표시값과 중복 판정에 사용할 환산 분
         * @throws MateException 입력 또는 환산 분이 양의 Int32 범위를 벗어나면 BDR001
         */
        fun of(
            value: Long,
            unit: BidDeadlineReminderUnit,
        ): BidDeadlineReminderInterval {
            // 먼저 입력 범위를 좁혀 Long 곱셈도 넘치지 않게 한 뒤 환산 결과를 검사한다.
            if (value !in 1..Int.MAX_VALUE.toLong()) invalidInterval()
            val minutes = value * unit.minutes.toLong()
            if (minutes > Int.MAX_VALUE) invalidInterval()
            return BidDeadlineReminderInterval(value.toInt(), unit, minutes.toInt())
        }

        private fun invalidInterval(): Nothing = throw MateException(BidDeadlineReminderErrorCode.INVALID_INTERVAL)
    }
}
