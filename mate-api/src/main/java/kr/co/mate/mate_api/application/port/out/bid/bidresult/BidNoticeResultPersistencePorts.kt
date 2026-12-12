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
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionOutcome
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetOutcome
import java.time.OffsetDateTime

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
        resolvedAt: OffsetDateTime,
    ): Boolean
}

interface BidNoticeResultSourcePayloadIngestionPort {
    fun findLogicalPageIncludingDeleted(query: BidNoticeResultLogicalPageQuery): BidNoticeResultSourcePayloadRecord?

    fun establishExpectedPageCount(
        targetId: Long,
        expectedPageCount: Int,
        updatedAt: OffsetDateTime,
    ): Boolean

    fun insert(command: BidNoticeResultSourcePayloadInsertCommand): BidNoticeResultSourcePayloadRecord

    fun hasActiveWindowFirstPage(query: BidNoticeResultLogicalPageQuery): Boolean

    fun markSourceReceivedIfComplete(
        targetId: Long,
        expectedPageCount: Int,
        resolvedAt: OffsetDateTime,
    ): Boolean
}

interface BidNoticeResultPageEvidencePort {
    fun save(command: BidNoticeResultPageEvidenceCommand)

    fun recordTerminalFailure(command: BidNoticeResultTerminalFailureCommand)
}

interface BidNoticeResultProjectionPort {
    /**
     * 한 결과 원문을 최신성 순서에 맞춰 저장하고 이번 처리에서 처음 공개된 실행을 알려준다.
     *
     * @param command 공고·분류번호·재입찰번호와 저장할 공식 결과 내용
     * @return 원문 적용 결론과 최초 공개된 결과 ID. 중복·과거 원문·후속 보강이면 ID는 비어 있다.
     * @throws kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException 같은 시각의 원문 내용이나 공식 종료 상태가 충돌할 때
     */
    fun apply(command: BidNoticeResultScalarProjectionCommand): BidNoticeResultProjectionOutcome

    /**
     * 결과가 없다는 정상 응답을 저장하되 새 개찰 완료로 판단하지 않는다.
     *
     * @param command 결과가 없음을 확인한 원문과 영향을 받는 결과 실행 ID
     * @return 원문 적용 결론. 최초 공개된 결과 ID는 항상 비어 있다.
     */
    fun applyNoRows(command: BidNoticeResultScalarNoRowsCommand): BidNoticeResultProjectionOutcome
}

/** 이번 수집에서 정상 처리한 개찰 요약 한 건과 그 내용이 속한 결과 실행의 관계를 기록한다. */
interface BidNoticeResultSummaryDiscoveryPort {
    fun record(command: BidNoticeResultScalarProjectionCommand.OpeningSummary)
}

interface BidNoticeResultWholeSetPort {
    /**
     * 기대한 페이지가 모두 정상 종료됐으면 전체 목록을 저장하고 처음 공개된 결과를 알려준다.
     *
     * @param command 확인할 수집 대상, 자료 종류와 서버 처리 시각
     * @return 전체 페이지 처리 결론과 예비가격으로 처음 공개된 결과 ID
     * @throws kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException 같은 시각의 전체 내용이 다를 때
     */
    fun finalizeIfReady(command: BidNoticeResultWholeSetFinalizeCommand): BidNoticeResultWholeSetOutcome
}
