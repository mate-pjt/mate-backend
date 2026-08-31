package kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기존 공고 진행·결과 조건으로 알림 관리 목록의 상호 배타적 분류 조건을 만든다. */
@Component
class AccountBidNoticeAlertCategoryConditionFactory(
    private val progressConditions: BidNoticeProgressConditionFactory,
) {
    /**
     * 기준 시각의 공고 상태를 상호 배타적인 분류 조건으로 변환한다.
     *
     * @param requestedAt 마감 여부 등 시간 기반 상태를 판정할 단일 기준 시각
     * @return 모든 [AccountBidNoticeAlertCategory]에 대응하는 배타적 조회 조건
     *
     * 개찰 완료 > 마감·취소 > 정정·재입찰 > 일반 순으로 상위 조건을 먼저 제외하므로 한 공고가 두 count에 포함되지 않는다.
     */
    fun conditions(requestedAt: OffsetDateTime): Map<AccountBidNoticeAlertCategory, Condition> {
        val resultCompleted = progressConditions.resultAvailableCondition()
        val closedOrCancelled =
            progressConditions
                .condition(BidNoticeProgressState.CLOSED, requestedAt)
                .or(progressConditions.condition(BidNoticeProgressState.CANCELLED, requestedAt))
        val correctedOrRebid = BID_NOTICES.STATUS.`in`(BidNoticeStatus.MODIFIED.name, BidNoticeStatus.REBID.name)

        val closed = resultCompleted.not().and(closedOrCancelled)
        val corrected = resultCompleted.not().and(closedOrCancelled.not()).and(correctedOrRebid)
        val general = resultCompleted.not().and(closedOrCancelled.not()).and(correctedOrRebid.not())
        return linkedMapOf(
            AccountBidNoticeAlertCategory.GENERAL to general,
            AccountBidNoticeAlertCategory.CORRECTED to corrected,
            AccountBidNoticeAlertCategory.CLOSED to closed,
            AccountBidNoticeAlertCategory.RESULT_COMPLETED to resultCompleted,
        )
    }
}
