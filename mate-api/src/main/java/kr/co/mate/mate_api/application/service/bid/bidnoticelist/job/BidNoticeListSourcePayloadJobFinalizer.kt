package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseFailure
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.application.service.bid.toUpsertCommands
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 공고·실패 기록과 공통 Job 완료 상태를 하나의 짧은 트랜잭션에서 확정한다. */
@Service
class BidNoticeListSourcePayloadJobFinalizer(
    private val bidNoticePersistencePort: BidNoticePersistencePort,
    private val sourcePayloadFailurePort: BidNoticeListSourcePayloadFailurePort,
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeListSourcePayloadPreparedResult,
    ): Boolean {
        processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false

        val completion =
            when (preparedResult) {
                is BidNoticeListSourcePayloadPreparedResult.Page -> finalizePage(claim, preparedResult)
                is BidNoticeListSourcePayloadPreparedResult.BatchFailure ->
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = NaraSourcePayloadJobStatus.FAILED,
                        itemCount = preparedResult.itemCount,
                        succeededItemCount = 0,
                        failedItemCount = preparedResult.itemCount,
                        excludedItemCount = 0,
                        completedAt = preparedResult.processedAt,
                        errorMessage = preparedResult.errorMessage,
                    )
            }

        check(processingJobPort.complete(completion)) {
            "잠근 공고 목록 원문 처리 Job을 완료 상태로 저장할 수 없습니다. jobId=${claim.jobId}"
        }
        return true
    }

    private fun finalizePage(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeListSourcePayloadPreparedResult.Page,
    ): NaraSourcePayloadJobCompleteCommand {
        val parseResult = preparedResult.parseResult
        val succeededItemCount = parseResult.parsedItems.size
        val failedItemCount = parseResult.itemFailures.size
        if (preparedResult.itemCount != succeededItemCount + failedItemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 목록 원문 item 수와 확정 결과 건수가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, itemCount=${preparedResult.itemCount}, " +
                    "succeededItemCount=$succeededItemCount, failedItemCount=$failedItemCount",
            )
        }

        bidNoticePersistencePort.upsertAll(parseResult.parsedItems.toUpsertCommands())
        recordCollectionRunNotices(preparedResult)
        sourcePayloadFailurePort.saveFailures(parseResult.itemFailures.map { it.toSaveCommand(preparedResult.sourcePayloadId) })

        return NaraSourcePayloadJobCompleteCommand(
            jobId = claim.jobId,
            processingToken = claim.processingToken,
            status = completedStatus(succeededItemCount, failedItemCount),
            itemCount = preparedResult.itemCount,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            excludedItemCount = 0,
            completedAt = preparedResult.processedAt,
        )
    }

    private fun recordCollectionRunNotices(preparedResult: BidNoticeListSourcePayloadPreparedResult.Page) {
        val collectionRunId = preparedResult.collectionRunId ?: return
        if (preparedResult.collectionOperation != NaraCollectionRunOperation.BID_NOTICE_LIST) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 목록 원문 처리 Job의 수집 작업 이름이 올바르지 않습니다. sourcePayloadId=${preparedResult.sourcePayloadId}",
            )
        }
        collectionRunNoticePort.recordNotices(
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = collectionRunId,
                sourcePayloadId = preparedResult.sourcePayloadId,
                noticeKeys = preparedResult.parseResult.parsedItems.map { it.toSourceKey() },
            ),
        )
    }

    private fun completedStatus(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): NaraSourcePayloadJobStatus =
        when {
            failedItemCount == 0 -> NaraSourcePayloadJobStatus.PROCESSED
            succeededItemCount == 0 -> NaraSourcePayloadJobStatus.FAILED
            else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
        }

    private fun NaraBidNoticeListParsedItem.toSourceKey(): BidNoticeSourceKey =
        BidNoticeSourceKey(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
        )

    private fun NaraBidNoticeListParseFailure.toSaveCommand(sourcePayloadId: Long): BidNoticeListSourcePayloadFailureSaveCommand =
        BidNoticeListSourcePayloadFailureSaveCommand(
            sourcePayloadId = sourcePayloadId,
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            errorCode = errorCode.name,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson,
        )
}
