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
    /**
     * 조회 시각을 기준으로 요청한 진행 상태에 해당하는 공고 조건을 만든다.
     *
     * @param state 조회할 공고 진행 상태
     * @param requestedAt 시작·마감 여부를 판정할 단일 기준 시각
     * @return 요청한 진행 상태에 해당하는 공고만 선택하는 조건
     *
     * 취소와 결과 발표를 먼저 제외한 뒤 예정·진행·마감을 판정해 한 공고가 서로 충돌하는 진행 상태로 해석되지 않게 한다.
     */
    fun condition(
        state: BidNoticeProgressState,
        requestedAt: OffsetDateTime,
    ): Condition {
        val cancelled = BID_NOTICES.STATUS.eq(BidNoticeStatus.CANCELLED.name)
        val resultAvailable = resultAvailableCondition()
        val notCancelledWithoutResult = cancelled.not().and(resultAvailable.not())
        val notStarted = BID_NOTICES.BID_BEGIN_DATE.isNotNull.and(BID_NOTICES.BID_BEGIN_DATE.gt(requestedAt))
        val started = BID_NOTICES.BID_BEGIN_DATE.isNull.or(BID_NOTICES.BID_BEGIN_DATE.le(requestedAt))
        val closingAt = bidNoticeClosingAt()
        val accepting = closingAt.isNull.or(closingAt.gt(requestedAt))

        return when (state) {
            BidNoticeProgressState.CANCELLED -> cancelled
            BidNoticeProgressState.RESULT_AVAILABLE -> cancelled.not().and(resultAvailable)
            BidNoticeProgressState.UPCOMING -> notCancelledWithoutResult.and(notStarted)
            BidNoticeProgressState.OPEN -> notCancelledWithoutResult.and(started).and(accepting)
            BidNoticeProgressState.CLOSED ->
                notCancelledWithoutResult
                    .and(started)
                    .and(closingAt.isNotNull)
                    .and(closingAt.le(requestedAt))
        }
    }

    /** 시작 전이거나 아직 마감되지 않은 공고에서 취소와 결과 발표를 한 번만 제외한다. */
    internal fun upcomingOrOpen(requestedAt: OffsetDateTime): Condition =
        BID_NOTICES.STATUS
            .ne(BidNoticeStatus.CANCELLED.name)
            .and(resultAvailableCondition().not())
            .and(beforeClosing(requestedAt))

    /** [upcomingOrOpen]에 아직 마감되지 않은 취소 공고를 더한다. 찾던 공고가 왜 없는지 알 수 있도록 검색할 때만 쓴다. */
    internal fun upcomingOpenOrCancelled(requestedAt: OffsetDateTime): Condition =
        BID_NOTICES.STATUS
            .eq(BidNoticeStatus.CANCELLED.name)
            .or(resultAvailableCondition().not())
            .and(beforeClosing(requestedAt))

    /**
     * 시작 전이거나 아직 마감되지 않은 때인지 본다.
     *
     * 시작일과 [bidNoticeClosingAt] 중 늦은 쪽이 조회 시각보다 뒤인지 본다. 마감일과 개찰일이 모두 없으면 끝나지 않은 것으로 본다.
     * 날짜 식은 `idx_bid_notices_upcoming_or_open` 인덱스와 같아야 한다. 다르면 건수를 셀 때마다 공고 표 전체를 읽는다.
     */
    private fun beforeClosing(requestedAt: OffsetDateTime): Condition =
        DSL
            .greatest(
                BID_NOTICES.BID_BEGIN_DATE,
                DSL.coalesce(
                    BID_NOTICES.BID_END_DATE,
                    BID_NOTICES.OPEN_DATE,
                    DSL.field("'infinity'::timestamptz", OffsetDateTime::class.java),
                ),
            ).gt(requestedAt)

    /**
     * 기존 공고 목록과 다른 조회가 공유할 결과 발표 조건을 만든다.
     *
     * 상태를 고정값으로 넣어 `idx_bn_result_available_notice` 부분 인덱스를 쓸 수 있게 한다.
     *
     * @return 삭제되지 않은 개찰·낙찰 결과 중 결과 발표 상태가 하나라도 존재하는 공고 조건
     */
    internal fun resultAvailableCondition(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_STATUS_NAMES.map { DSL.inline(it) }))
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
