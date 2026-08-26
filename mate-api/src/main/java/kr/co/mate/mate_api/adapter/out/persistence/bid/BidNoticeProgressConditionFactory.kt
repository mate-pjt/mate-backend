package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import org.jooq.Condition
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기존 공고 목록과 분류 행 목록이 같은 진행 상태 판정을 사용하게 한다. */
@Component
class BidNoticeProgressConditionFactory {
    /** 조회 시각을 기준으로 요청한 진행 상태에 해당하는 공고 조건을 만든다. */
    fun condition(
        state: BidNoticeProgressState,
        requestedAt: OffsetDateTime,
    ): Condition {
        val cancelled = BID_NOTICES.STATUS.eq(BidNoticeStatus.CANCELLED.name)
        val resultAvailable = resultAvailable()
        val notCancelledWithoutResult = cancelled.not().and(resultAvailable.not())
        val notStarted = BID_NOTICES.BID_BEGIN_DATE.isNotNull.and(BID_NOTICES.BID_BEGIN_DATE.gt(requestedAt))
        val started = BID_NOTICES.BID_BEGIN_DATE.isNull.or(BID_NOTICES.BID_BEGIN_DATE.le(requestedAt))
        val accepting = BID_NOTICES.BID_END_DATE.isNull.or(BID_NOTICES.BID_END_DATE.gt(requestedAt))

        return when (state) {
            BidNoticeProgressState.CANCELLED -> cancelled
            BidNoticeProgressState.RESULT_AVAILABLE -> cancelled.not().and(resultAvailable)
            BidNoticeProgressState.UPCOMING -> notCancelledWithoutResult.and(notStarted)
            BidNoticeProgressState.OPEN -> notCancelledWithoutResult.and(started).and(accepting)
            BidNoticeProgressState.CLOSED ->
                notCancelledWithoutResult
                    .and(started)
                    .and(BID_NOTICES.BID_END_DATE.isNotNull)
                    .and(BID_NOTICES.BID_END_DATE.le(requestedAt))
        }
    }

    /** 결과 발표로 보는 상태가 하나라도 저장된 공고인지 확인한다. */
    private fun resultAvailable(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_STATUS_NAMES))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull),
        )

    companion object {
        /** 목록 진행 상태와 page 보강이 함께 사용하는 결과 발표 상태 이름이다. */
        internal val RESULT_AVAILABLE_STATUS_NAMES =
            setOf(
                BidNoticeResultStatus.OPENED,
                BidNoticeResultStatus.AWARD_PENDING,
                BidNoticeResultStatus.AWARDED,
                BidNoticeResultStatus.UNSUCCESSFUL,
                BidNoticeResultStatus.REBID,
            ).map { it.name }.toSet()
    }
}
