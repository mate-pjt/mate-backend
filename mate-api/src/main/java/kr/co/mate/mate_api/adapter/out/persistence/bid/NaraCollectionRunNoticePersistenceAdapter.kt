package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Query
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 수집 실행에서 발견된 공고 목록 저장 port의 jOOQ 구현체다.
 */
@Repository
class NaraCollectionRunNoticePersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : NaraCollectionRunNoticePort {
    /**
     * 수집 실행에 현재 활성 상태로 연결된 공고 key만 조회한다.
     */
    override fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey> =
        dsl
            .select(
                NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO,
                NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD,
            ).from(NARA_COLLECTION_RUN_NOTICES)
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .fetch { row ->
                BidNoticeSourceKey(
                    bidNtceNo = required(row[NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO], "수집 실행 공고번호가 없습니다."),
                    bidNtceOrd = required(row[NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD], "수집 실행 공고차수가 없습니다."),
                )
            }.toSet()

    /**
     * 공고번호/차수로 bid_notices row를 찾은 뒤 수집 실행-공고 연결 row를 저장한다.
     *
     * 같은 수집 실행에서 같은 공고가 다시 들어오면 unique 충돌을 무시해 재처리를 멱등하게 만든다.
     */
    @Transactional
    override fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult {
        val uniqueKeys = command.noticeKeys.distinct()
        if (uniqueKeys.isEmpty()) return NaraCollectionRunNoticeRecordResult.EMPTY

        val notices = findBidNoticeIds(uniqueKeys)
        verifyAllKeysFound(uniqueKeys, notices)

        val savedAt = OffsetDateTime.now(clock)
        val queries =
            notices.map { notice ->
                notice.toInsertQuery(
                    collectionRunId = command.collectionRunId,
                    sourcePayloadId = command.sourcePayloadId,
                    savedAt = savedAt,
                )
            }
        val recordedCount = dsl.batch(queries).execute().count { it > 0 }

        return NaraCollectionRunNoticeRecordResult(
            requestedCount = uniqueKeys.size,
            recordedCount = recordedCount,
        )
    }

    private fun findBidNoticeIds(keys: List<BidNoticeSourceKey>): List<BidNoticeKeyWithId> =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
            ).from(BID_NOTICES)
            .where(BID_NOTICES.DELETED_AT.isNull)
            .and(keys.toNoticeKeyCondition())
            .fetch { row ->
                BidNoticeKeyWithId(
                    bidNoticeId = required(row[BID_NOTICES.ID], "수집 실행에 연결할 공고 id가 없습니다."),
                    bidNtceNo = required(row[BID_NOTICES.BID_NTCE_NO], "수집 실행에 연결할 공고번호가 없습니다."),
                    bidNtceOrd = required(row[BID_NOTICES.BID_NTCE_ORD], "수집 실행에 연결할 공고차수가 없습니다."),
                )
            }

    private fun verifyAllKeysFound(
        requestedKeys: List<BidNoticeSourceKey>,
        foundNotices: List<BidNoticeKeyWithId>,
    ) {
        val foundKeys = foundNotices.map { BidNoticeSourceKey(it.bidNtceNo, it.bidNtceOrd) }.toSet()
        val missingKeys = requestedKeys.filter { it !in foundKeys }

        if (missingKeys.isNotEmpty()) {
            persistenceError("수집 실행에 연결할 공고를 찾을 수 없습니다. missingKeys=$missingKeys")
        }
    }

    private fun List<BidNoticeSourceKey>.toNoticeKeyCondition(): Condition {
        var condition: Condition = DSL.falseCondition()

        forEach { key ->
            condition =
                condition.or(
                    BID_NOTICES.BID_NTCE_NO
                        .eq(key.bidNtceNo)
                        .and(BID_NOTICES.BID_NTCE_ORD.eq(key.bidNtceOrd)),
                )
        }

        return condition
    }

    private fun BidNoticeKeyWithId.toInsertQuery(
        collectionRunId: Long,
        sourcePayloadId: Long,
        savedAt: OffsetDateTime,
    ): Query =
        dsl
            .insertInto(NARA_COLLECTION_RUN_NOTICES)
            .set(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID, collectionRunId)
            .set(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID, bidNoticeId)
            .set(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_NO, bidNtceNo)
            .set(NARA_COLLECTION_RUN_NOTICES.BID_NTCE_ORD, bidNtceOrd)
            .set(NARA_COLLECTION_RUN_NOTICES.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(NARA_COLLECTION_RUN_NOTICES.CREATED_AT, savedAt)
            .set(NARA_COLLECTION_RUN_NOTICES.UPDATED_AT, savedAt)
            .onDuplicateKeyIgnore()

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            message,
        )
}

private data class BidNoticeKeyWithId(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
)
