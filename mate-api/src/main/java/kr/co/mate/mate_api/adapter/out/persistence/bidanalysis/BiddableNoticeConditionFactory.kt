package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeSupersededRoundConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.bidNoticeClosingAt
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** AI 투찰가를 만들고 보여 줄 공고를 공고 목록과 같은 기준으로 가린다. */
@Component
internal class BiddableNoticeConditionFactory(
    private val progress: BidNoticeProgressConditionFactory,
    private val supersededRounds: BidNoticeSupersededRoundConditionFactory,
) {
    /** 취소되지도, 새 차수로 바뀌지도 않은 공고다. */
    fun isValid(): Condition = BID_NOTICES.STATUS.ne(BidNoticeStatus.CANCELLED.name).and(supersededRounds.notSuperseded())

    /** 그중 결과가 나오지 않았고 마감이 [now]보다 뒤인 공고다. 언제 마감하는지 모르는 공고는 뺀다. */
    fun isOpen(now: OffsetDateTime): Condition = isValid().and(progress.upcomingOrOpen(now)).and(bidNoticeClosingAt().gt(now))

    /** 투찰을 마감하는 시각이다. [isValid]가 아니거나 결과가 벌써 나왔으면 null이다. */
    fun closesAt(): Field<OffsetDateTime?> = DSL.`when`(isValid().andNot(progress.resultAvailableCondition()), bidNoticeClosingAt())
}
