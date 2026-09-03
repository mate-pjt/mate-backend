package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 모든 사용자용 공고 조회가 동일한 공개 여부 조건을 사용하게 한다. */
@Component
class BidNoticeUserPublicationConditionFactory {
    /**
     * 조회 중인 공고 ID에 사용자 공개 기록이 있는지 확인하는 조회 조건을 만든다.
     *
     * @param bidNoticeId 사용자 공개 기록과 대조할 조회 대상 공고 ID 필드
     * @return 해당 공고의 사용자 공개 기록이 한 건 이상 있을 때 참이 되는 조건
     */
    fun existsFor(bidNoticeId: Field<Long?>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_USER_PUBLICATIONS)
                .where(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.eq(bidNoticeId)),
        )
}
