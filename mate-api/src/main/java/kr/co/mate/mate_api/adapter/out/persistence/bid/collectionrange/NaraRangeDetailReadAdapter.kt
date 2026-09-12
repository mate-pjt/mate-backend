package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNotice
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationState
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** LEFT JOIN 후 필수 연결을 검산하여 손상된 membership을 작은 정상 집합으로 축소하지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeDetailReadAdapter(
    private val dsl: DSLContext,
) : NaraRangeDetailReadPort {
    override fun operations(runId: Long): List<NaraRangeOperationState> {
        val o = NARA_COLLECTION_RUN_OPERATIONS
        return dsl
            .select(o.OPERATION, o.STATUS)
            .from(o)
            .where(o.COLLECTION_RUN_ID.eq(runId))
            .and(o.DELETED_AT.isNull)
            .fetch { row ->
                NaraRangeOperationState(
                    value<NaraCollectionRunOperation>(row[o.OPERATION]),
                    value<NaraCollectionRunOperationStatus>(row[o.STATUS]),
                )
            }
    }

    override fun notices(
        runId: Long,
        afterBidNoticeId: Long?,
        limit: Int,
    ): List<NaraRangeNotice> {
        require(limit in 1..1001)
        val n = NARA_COLLECTION_RUN_NOTICES
        val b = BID_NOTICES
        val condition =
            n.COLLECTION_RUN_ID
                .eq(runId)
                .and(n.DELETED_AT.isNull)
                .let { if (afterBidNoticeId == null) it else it.and(n.BID_NOTICE_ID.gt(afterBidNoticeId)) }
        return dsl
            .select(n.BID_NOTICE_ID, n.BID_NTCE_NO, n.BID_NTCE_ORD, b.ID, b.BID_NTCE_NO, b.BID_NTCE_ORD, b.BID_TYPE, b.DELETED_AT)
            .from(n)
            .leftJoin(b)
            .on(b.ID.eq(n.BID_NOTICE_ID))
            .where(condition)
            .orderBy(n.BID_NOTICE_ID)
            .limit(limit)
            .fetch { row ->
                if (row[b.ID] == null ||
                    row[b.DELETED_AT] != null ||
                    row[n.BID_NTCE_NO] != row[b.BID_NTCE_NO] ||
                    row[n.BID_NTCE_ORD] != row[b.BID_NTCE_ORD]
                ) {
                    invalid()
                }
                NaraRangeNotice(
                    row[n.BID_NOTICE_ID] ?: invalid(),
                    row[n.BID_NTCE_NO] ?: invalid(),
                    row[n.BID_NTCE_ORD] ?: invalid(),
                    value<BidType>(row[b.BID_TYPE]),
                )
            }
    }

    /** 알 수 없는 저장 enum은 기본값으로 대체하지 않아 부분 결과를 정상으로 반환하지 않는다. */
    private inline fun <reified T : Enum<T>> value(raw: String?): T = enumValues<T>().firstOrNull { it.name == raw } ?: invalid()

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
