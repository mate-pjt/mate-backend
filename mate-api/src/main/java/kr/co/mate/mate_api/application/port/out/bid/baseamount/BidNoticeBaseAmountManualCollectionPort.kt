package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionNotice
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionPendingRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionStaleRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime
import java.util.UUID

/** 수동 기초금액/A 요청의 잠금, 저장과 상태 전이를 담당하는 persistence port다. */
interface BidNoticeBaseAmountManualCollectionPort {
    fun lockIdempotencyKey(idempotencyKey: String)

    fun lockRequestKey(requestKey: String)

    fun findByIdempotencyKey(idempotencyKey: String): BidNoticeBaseAmountManualCollectionRecord?

    fun lockActiveNotice(bidNoticeId: Long): BidNoticeBaseAmountManualCollectionNotice?

    fun findActive(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountManualCollectionRecord?

    fun insert(command: BidNoticeBaseAmountManualCollectionInsertCommand): BidNoticeBaseAmountManualCollectionRecord

    fun findPending(limit: Int): List<BidNoticeBaseAmountManualCollectionPendingRecord>

    fun claim(
        requestId: Long,
        processingToken: UUID,
        claimedAt: OffsetDateTime,
    ): BidNoticeBaseAmountManualCollectionRecord?

    fun findByIdForUpdate(requestId: Long): BidNoticeBaseAmountManualCollectionRecord?

    fun findByProcessingJobIdForUpdate(processingJobId: Long): BidNoticeBaseAmountManualCollectionRecord?

    fun linkProcessingJob(
        requestId: Long,
        processingToken: UUID,
        processingJobId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean

    fun complete(command: BidNoticeBaseAmountManualCollectionCompleteCommand): Boolean

    fun fail(command: BidNoticeBaseAmountManualCollectionFailCommand): Boolean

    fun findStaleProcessing(
        startedBefore: OffsetDateTime,
        limit: Int,
    ): List<BidNoticeBaseAmountManualCollectionStaleRecord>

    fun recoverPending(
        requestId: Long,
        processingToken: UUID,
        updatedAt: OffsetDateTime,
    ): Boolean
}
