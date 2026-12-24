package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 참여할 공고를 고르는 조회가 같은 기준으로 옛 차수를 제외하게 한다. */
@Component
class BidNoticeSupersededRoundConditionFactory(
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
) {
    /**
     * 조회 중인 공고를 대신하는 새 차수가 없는지 확인하는 조건을 만든다.
     *
     * 새 차수가 정정이면 사용자에게 공개된 뒤에만 옛 차수를 대신한다. 공개 전에 숨기면 공고가 목록에서 통째로 사라진다.
     * 취소된 새 차수는 공개를 기다리지 않는다. 이미 취소된 공고를 참여할 수 있는 것처럼 보여 주지 않기 위해서다.
     * 숫자가 아닌 차수는 앞뒤를 정할 수 없어 다른 차수를 숨기지도, 숨겨지지도 않는다.
     * 첫 차수(000)는 어떤 차수보다도 뒤일 수 없으므로 미리 빼서, 거의 모든 공고가 자기 자신을 다시 읽지 않게 한다.
     *
     * @return 같은 공고번호에 이 공고를 대신하는 새 차수가 없을 때 참이 되는 조건
     */
    fun notSuperseded(): Condition {
        val newer = BID_NOTICES.`as`("newer_round")
        return DSL.notExists(
            DSL
                .selectOne()
                .from(newer)
                .where(newer.BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
                .and(newer.BID_NTCE_ORD.ne(DSL.inline(FIRST_ROUND)))
                .and(bidNoticeRoundNumber(newer.BID_NTCE_ORD).gt(bidNoticeRoundNumber(BID_NOTICES.BID_NTCE_ORD)))
                .and(newer.DELETED_AT.isNull)
                .and(newer.STATUS.eq(BidNoticeStatus.CANCELLED.name).or(publicationConditionFactory.existsFor(newer.ID))),
        )
    }

    private companion object {
        const val FIRST_ROUND = "000"
    }
}
