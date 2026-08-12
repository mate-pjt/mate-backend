package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetPage
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 확정된 DETAIL snapshot에서 PENDING target을 ID keyset으로 읽는다. */
@Repository
class BidNoticeResultUnresolvedTargetPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultUnresolvedTargetQueryPort {
    override fun find(
        collectionRunId: Long,
        afterTargetId: Long?,
        limit: Int,
    ): BidNoticeResultUnresolvedTargetPage {
        val markerCount =
            dsl
                .select(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
                .from(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS)
                .where(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_RUN_ID.eq(collectionRunId))
                .fetchOne(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
        val detailTargetCount =
            dsl.fetchCount(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                    .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(DETAIL)),
            )
        val deletedNoticePendingTargetCount =
            dsl.fetchCount(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                    .join(BID_NOTICES)
                    .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID))
                    .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(DETAIL))
                    .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(PENDING))
                    .and(BID_NOTICES.DELETED_AT.isNotNull),
            )
        var condition =
            BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID
                .eq(collectionRunId)
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(DETAIL))
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(PENDING))
        afterTargetId?.let { condition = condition.and(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.gt(it)) }
        val targets =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                    BID_NOTICES.BID_NTCE_NO,
                    BID_NOTICES.BID_NTCE_ORD,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                    BID_NOTICE_RESULTS.BID_CLSFC_NO,
                    BID_NOTICE_RESULTS.RBID_NO,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .leftJoin(BID_NOTICE_RESULTS)
                .on(BID_NOTICE_RESULTS.ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .where(condition)
                .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
                .limit(limit)
                .fetch { row ->
                    BidNoticeResultUnresolvedTargetRecord(
                        required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "target ID가 없습니다."),
                        enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE], "target stage"),
                        enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION], "source operation"),
                        enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE], "business type"),
                        required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "notice ID가 없습니다."),
                        required(row[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
                        required(row[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
                        row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID],
                        row[BID_NOTICE_RESULTS.BID_CLSFC_NO],
                        row[BID_NOTICE_RESULTS.RBID_NO],
                        required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY], "directRequestKey가 없습니다."),
                    )
                }
        return BidNoticeResultUnresolvedTargetPage(markerCount, detailTargetCount, deletedNoticePendingTargetCount, targets)
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val DETAIL = "DETAIL"
        const val PENDING = "PENDING"
    }
}
