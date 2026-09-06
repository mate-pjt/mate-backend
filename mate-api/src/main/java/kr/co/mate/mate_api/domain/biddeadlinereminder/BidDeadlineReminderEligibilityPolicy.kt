package kr.co.mate.mate_api.domain.biddeadlinereminder

import java.time.OffsetDateTime

/** 장애 복구는 허용하지만 새 규칙·새 마감의 과거 예정 시점은 소급하지 않는 시간 규칙이다. */
object BidDeadlineReminderEligibilityPolicy {
    /**
     * 현재 간격의 예정 시점이 도래했고 입찰 마감 전인지 판정한다.
     * @param deadline 현재 DB에 저장된 입찰 마감. null이면 대상이 아니다.
     * @param noticeEligibleFrom 현재 마감의 적용 시작. 미확정 null이면 대상이 아니다.
     * @param ruleEffectiveFrom 현재 규칙 간격의 적용 시작
     * @param offsetMinutes 양의 Int32 환산 분
     * @param now 필요한 행 잠금 후 확인한 업무 시각
     * @return 예정 시각을 포함하고 마감 시각은 제외하는 구간이며 두 적용 시작도 예정 시각 이하일 때 true
     * @throws IllegalArgumentException 환산 분이 양수가 아니면 호출 계약 위반
     */
    fun isDue(
        deadline: OffsetDateTime?,
        noticeEligibleFrom: OffsetDateTime?,
        ruleEffectiveFrom: OffsetDateTime,
        offsetMinutes: Int,
        now: OffsetDateTime,
    ): Boolean {
        require(offsetMinutes > 0)
        if (deadline == null || noticeEligibleFrom == null) return false
        val scheduled = deadline.minusMinutes(offsetMinutes.toLong())
        return !scheduled.isAfter(now) &&
            now.isBefore(deadline) &&
            !ruleEffectiveFrom.isAfter(scheduled) &&
            !noticeEligibleFrom.isAfter(scheduled)
    }
}
