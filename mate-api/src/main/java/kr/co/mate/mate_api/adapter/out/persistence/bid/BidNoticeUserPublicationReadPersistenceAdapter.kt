package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 삭제되지 않은 공고에 사용자 공개 기록이 있는지 저장소에서 확인한다. */
@Repository
internal class BidNoticeUserPublicationReadPersistenceAdapter(
    private val dsl: DSLContext,
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
) : BidNoticeUserPublicationReadPort {
    /** 공개 기록이 남아 있어도 공고가 삭제됐다면 사용자에게 공개되지 않은 것으로 판단한다. */
    override fun isPublished(bidNoticeId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .and(publicationConditionFactory.existsFor(BID_NOTICES.ID)),
        )
}
