package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultLogicalPageQuery
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultPageEvidenceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarNoRowsCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultTerminalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultNoticeKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultParentNotice
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult

interface BidNoticeResultSourcePayloadPort {
    fun findByProcessingJobId(processingJobId: Long): BidNoticeResultSourcePayloadRecord?

    fun findForUpdate(sourcePayloadId: Long): BidNoticeResultSourcePayloadRecord?
}

interface BidNoticeResultFinalizationContextPort {
    fun findTarget(targetId: Long): BidNoticeResultLockedTarget?

    fun findTargetForUpdate(targetId: Long): BidNoticeResultLockedTarget?

    fun findActiveNoticesForUpdate(keys: Set<BidNoticeResultNoticeKey>): Map<BidNoticeResultNoticeKey, BidNoticeResultParentNotice>

    fun findTargetResultIdsForUpdate(targetId: Long): List<Long>

    fun markTargetNoData(
        targetId: Long,
        resolvedAt: java.time.OffsetDateTime,
    ): Boolean
}

interface BidNoticeResultSourcePayloadIngestionPort {
    fun findLogicalPageIncludingDeleted(query: BidNoticeResultLogicalPageQuery): BidNoticeResultSourcePayloadRecord?

    fun establishExpectedPageCount(
        targetId: Long,
        expectedPageCount: Int,
        updatedAt: java.time.OffsetDateTime,
    ): Boolean

    fun insert(command: BidNoticeResultSourcePayloadInsertCommand): BidNoticeResultSourcePayloadRecord

    fun hasActiveWindowFirstPage(query: BidNoticeResultLogicalPageQuery): Boolean

    fun markSourceReceivedIfComplete(
        targetId: Long,
        expectedPageCount: Int,
        resolvedAt: java.time.OffsetDateTime,
    ): Boolean
}

interface BidNoticeResultPageEvidencePort {
    fun save(command: BidNoticeResultPageEvidenceCommand)

    fun recordTerminalFailure(command: BidNoticeResultTerminalFailureCommand)
}

interface BidNoticeResultProjectionPort {
    fun apply(command: BidNoticeResultScalarProjectionCommand): BidNoticeResultProjectionApplyResult

    fun applyNoRows(command: BidNoticeResultScalarNoRowsCommand): BidNoticeResultProjectionApplyResult
}

/** 이번 Run의 정상 opening summary item과 resolved result 실행의 소유 관계를 기록한다. */
interface BidNoticeResultSummaryDiscoveryPort {
    fun record(command: BidNoticeResultScalarProjectionCommand.OpeningSummary)
}

interface BidNoticeResultWholeSetPort {
    fun finalizeIfReady(command: BidNoticeResultWholeSetFinalizeCommand): BidNoticeResultWholeSetFinalizeResult
}
