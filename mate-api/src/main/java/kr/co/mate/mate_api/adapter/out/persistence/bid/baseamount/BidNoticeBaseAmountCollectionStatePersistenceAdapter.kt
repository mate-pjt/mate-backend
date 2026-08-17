package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionLifecycleSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCompleteSnapshotSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountCollectionStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** collection state row의 조회·잠금과 application이 결정한 상태 저장을 담당한다. */
@Repository
class BidNoticeBaseAmountCollectionStatePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountCollectionStatePort {
    /** 공고별 collection state를 잠금 없이 일괄 조회한다. */
    override fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountCollectionState> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.`in`(orderedIds))
            .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
            .fetch { it.toDomain() }
            .associateBy(BidNoticeBaseAmountCollectionState::bidNoticeId)
    }

    /** 공고 ID 순서로 collection state를 잠그고 누락된 대상이 없는지 검산한다. */
    override fun lockAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountCollectionState> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        val states =
            dsl
                .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.`in`(orderedIds))
                .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                .forUpdate()
                .fetch { it.toDomain() }
        if (states.size != orderedIds.size) {
            persistenceError("잠글 기초금액 collection state 수가 대상 공고 수와 일치하지 않습니다.")
        }
        return states.associateBy(BidNoticeBaseAmountCollectionState::bidNoticeId)
    }

    /** 공식 값이 확인된 state를 공개 상태로 저장한다. */
    override fun markPublished(
        stateId: Long,
        updatedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS, BidNoticeBaseAmountPublicationStatus.PUBLISHED.name)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_ENDED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_END_REASON, null as String?)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID.eq(stateId))
                .execute()
        requireSingle(affected, "기초금액 collection state 공개 상태를 저장할 수 없습니다. stateId=$stateId")
    }

    /** application이 결정한 collection lifecycle을 한 행에 저장한다. */
    override fun saveLifecycle(command: BidNoticeBaseAmountCollectionLifecycleSaveCommand) {
        val affected =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS, command.publicationStatus.name)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_CHECKED_AT, command.lastCheckedAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT, command.nextCheckAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_ENDED_AT, command.recheckEndedAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_END_REASON, command.recheckEndReason)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT, command.updatedAt)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID.eq(command.stateId))
                .execute()
        requireSingle(affected, "기초금액 collection lifecycle을 저장할 수 없습니다. stateId=${command.stateId}")
    }

    /** 기존보다 최신인 payload에 한해 complete snapshot pair를 조건부 저장한다. */
    override fun saveCompleteSnapshot(command: BidNoticeBaseAmountCompleteSnapshotSaveCommand): Boolean {
        val affected =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT, command.sourcePayloadFetchedAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT, command.updatedAt)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID.eq(command.stateId))
                .and(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT.isNull
                        .or(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT.lt(command.sourcePayloadFetchedAt)),
                ).execute()
        if (affected !in 0..1) {
            persistenceError("완전 단건 snapshot 영향 건수가 올바르지 않습니다. stateId=${command.stateId}, affected=$affected")
        }
        return affected == 1
    }

    /** 반드시 단건이어야 하는 write의 영향 건수를 검증한다. */
    private fun requireSingle(
        affected: Int,
        errorMessage: String,
    ) {
        if (affected != 1) persistenceError("$errorMessage affected=$affected")
    }

    /** collection state record를 domain 상태로 변환한다. */
    private fun BidNoticeBaseAmountCollectionStatesRecord.toDomain(): BidNoticeBaseAmountCollectionState =
        BidNoticeBaseAmountCollectionState(
            id = required(id, "collection state ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "collection state 공고 ID가 없습니다."),
            publicationStatus =
                required(publicationStatus, "기초금액 공개 상태가 없습니다.").let { value ->
                    runCatching { BidNoticeBaseAmountPublicationStatus.valueOf(value) }
                        .getOrElse { persistenceError("기초금액 공개 상태가 올바르지 않습니다. value=$value") }
                },
            lastCheckedAt = lastCheckedAt,
            lastCompleteSnapshotAt = lastCompleteSnapshotAt,
            lastCompleteSourcePayloadId = lastCompleteSourcePayloadId,
            nextCheckAt = nextCheckAt,
            recheckEndedAt = recheckEndedAt,
            recheckEndReason = recheckEndReason,
        )

    /** persistence mapping에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** persistence 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
