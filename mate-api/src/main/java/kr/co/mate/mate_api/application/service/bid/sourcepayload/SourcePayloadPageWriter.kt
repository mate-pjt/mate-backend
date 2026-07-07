package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParseFailure
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParseResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticeParsedItem
import kr.co.mate.mate_api.application.service.bid.toUpsertCommands
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
class SourcePayloadPageWriter(
    private val bidNoticePersistencePort: BidNoticePersistencePort,
    private val sourcePayloadProcessingPort: SourcePayloadProcessingPort,
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val clock: Clock,
) {
    /**
     * 정상 공고 저장, item 실패 저장, 원문 JSON 저장 데이터의 완료 상태를 하나의 트랜잭션으로 반영한다.
     *
     * 완료 직전에 processing token으로 row를 잠가 stale worker가 공고를 쓰지 못하게 막는다.
     */
    @Transactional
    fun write(
        claim: SourcePayloadClaimResult,
        parseResult: NaraBidNoticeParseResult,
    ): SourcePayloadProcessResult {
        val lockedClaim =
            sourcePayloadProcessingPort.findClaimForUpdate(
                sourcePayloadId = claim.id,
                processingToken = claim.processingToken,
            ) ?: return SourcePayloadProcessResult.skipped(claim.id)

        val succeededItemCount = parseResult.parsedItems.size
        val failedItemCount = parseResult.itemFailures.size
        val completedStatus = completedStatus(failedItemCount)

        bidNoticePersistencePort.upsertAll(parseResult.parsedItems.toUpsertCommands())
        recordCollectionRunNoticesIfNeeded(lockedClaim, parseResult)
        sourcePayloadProcessingPort.saveFailures(parseResult.itemFailures.map { it.toSaveCommand(lockedClaim.id) })
        val completed =
            sourcePayloadProcessingPort.complete(
                SourcePayloadCompleteCommand(
                    sourcePayloadId = lockedClaim.id,
                    processingToken = lockedClaim.processingToken,
                    status = completedStatus,
                    succeededItemCount = succeededItemCount,
                    failedItemCount = failedItemCount,
                    completedAt = OffsetDateTime.now(clock),
                ),
            )
        if (!completed) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "원문 JSON 저장 데이터 완료 상태를 저장할 수 없습니다. id=${claim.id}")
        }

        return SourcePayloadProcessResult(
            sourcePayloadId = claim.id,
            processed = true,
            status = completedStatus,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
        )
    }

    private fun completedStatus(failedItemCount: Int): SourcePayloadStatus =
        if (failedItemCount == 0) {
            SourcePayloadStatus.PROCESSED
        } else {
            SourcePayloadStatus.PROCESSED_WITH_ERRORS
        }

    /**
     * 수집 실행 흐름으로 들어온 공고 목록 원문 JSON이면, 이번 실행에서 발견한 공고를 공고 단위로 기록한다.
     */
    private fun recordCollectionRunNoticesIfNeeded(
        claim: SourcePayloadClaimResult,
        parseResult: NaraBidNoticeParseResult,
    ) {
        val collectionRunId = claim.collectionRunId ?: return
        if (claim.collectionOperation != NaraCollectionRunOperation.BID_NOTICE_LIST) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 목록 원문 JSON 저장 데이터의 수집 작업 이름이 올바르지 않습니다.")
        }

        collectionRunNoticePort.recordNotices(
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = collectionRunId,
                sourcePayloadId = claim.id,
                noticeKeys = parseResult.parsedItems.map { it.toSourceKey() },
            ),
        )
    }

    private fun NaraBidNoticeParsedItem.toSourceKey(): BidNoticeSourceKey =
        BidNoticeSourceKey(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
        )

    private fun NaraBidNoticeParseFailure.toSaveCommand(sourcePayloadId: Long): SourcePayloadFailureSaveCommand =
        SourcePayloadFailureSaveCommand(
            sourcePayloadId = sourcePayloadId,
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            errorCode = errorCode.name,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson,
        )
}
