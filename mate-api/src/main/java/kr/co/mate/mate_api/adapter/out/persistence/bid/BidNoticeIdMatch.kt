package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.Field
import org.jooq.Table
import org.jooq.impl.DSL

/** 공고가 조건에 맞는 공고 ID 목록에 있는지 확인하는 방식이다. 고르는 공고는 같고 읽는 양만 다르다. */
internal enum class BidNoticeIdMatch {
    /** 공고마다 목록에 있는지 찾아본다. 확인할 공고가 적을 때 필요한 만큼만 읽는다. */
    PER_NOTICE {
        override fun condition(
            noticeId: Field<Long?>,
            matching: Condition,
            source: Table<*>,
        ): Condition = DSL.exists(DSL.selectOne().from(source).where(noticeId.eq(BID_NOTICES.ID), matching))
    },

    /** 맞는 공고 ID를 한 번에 모아 두고 비교한다. 확인할 공고가 수만 건일 때 같은 인덱스를 공고마다 다시 찾지 않는다. */
    COLLECTED {
        override fun condition(
            noticeId: Field<Long?>,
            matching: Condition,
            source: Table<*>,
        ): Condition = BID_NOTICES.ID.`in`(DSL.select(noticeId).from(source).where(matching))
    },
    ;

    /** [source]에서 [matching]에 맞는 행의 [noticeId]에 바깥 공고가 있는지 본다. [matching]은 바깥 공고를 참조하지 않아야 한다. */
    abstract fun condition(
        noticeId: Field<Long?>,
        matching: Condition,
        source: Table<*>,
    ): Condition
}
