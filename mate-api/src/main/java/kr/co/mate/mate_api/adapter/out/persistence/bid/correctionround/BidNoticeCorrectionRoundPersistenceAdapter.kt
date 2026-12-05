package kr.co.mate.mate_api.adapter.out.persistence.bid.correctionround

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundQueryPort
import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 같은 원본 공고번호의 공개 차수 행을 jOOQ로 읽는다. */
@Repository
internal class BidNoticeCorrectionRoundPersistenceAdapter(
    private val dsl: DSLContext,
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
) : BidNoticeCorrectionRoundQueryPort {
    /** 기준 행에서 원본 공고번호를 꺼내 같은 번호의 행을 자기 자신과 조인하고, 각 차수 행에 공개·미삭제 조건을 건다. */
    override fun findPublicRounds(bidNoticeId: Long): List<BidNoticeCorrectionRoundReadModel> {
        val base = BID_NOTICES.`as`("base_notice")
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.NOTICE_CHANGED_AT,
                BID_NOTICES.CHANGE_REASON,
                BID_NOTICES.NOTICE_PUBLISHED_AT,
            ).from(BID_NOTICES)
            .join(base)
            .on(base.BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
            .where(base.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(publicationConditionFactory.existsFor(BID_NOTICES.ID))
            .fetch { row ->
                BidNoticeCorrectionRoundReadModel(
                    bidNoticeId = requireNotNull(row[BID_NOTICES.ID]),
                    bidNtceNo = requireNotNull(row[BID_NOTICES.BID_NTCE_NO]),
                    bidNtceOrd = requireNotNull(row[BID_NOTICES.BID_NTCE_ORD]),
                    noticeChangedAt = row[BID_NOTICES.NOTICE_CHANGED_AT],
                    changeReason = row[BID_NOTICES.CHANGE_REASON],
                    noticePublishedAt = row[BID_NOTICES.NOTICE_PUBLISHED_AT],
                )
            }
    }
}
