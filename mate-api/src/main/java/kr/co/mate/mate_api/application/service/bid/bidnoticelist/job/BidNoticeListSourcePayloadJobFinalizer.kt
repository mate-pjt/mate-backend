package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckLifecyclePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseFailure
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
    private val attachmentPersistencePort: BidNoticeAttachmentPersistencePort,
    private val sourcePayloadFailurePort: BidNoticeListSourcePayloadFailurePort,
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val bidNoticeResultRecheckLifecyclePort: BidNoticeResultRecheckLifecyclePort,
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

        validateUpsertCommands(preparedResult)
        val upsertResult =
            try {
                bidNoticePersistencePort.upsertAll(preparedResult.upsertCommands)
            } catch (exception: BidNoticeBusinessTypeConflictException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문의 업무 유형이 기존 공고와 충돌합니다. " +
                        "sourcePayloadId=${preparedResult.sourcePayloadId}, cause=${exception.message}",
                )
            }
        if (upsertResult.totalCount != preparedResult.upsertCommands.size) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 저장 대상과 DB 처리 결과 건수가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, targetCount=${preparedResult.upsertCommands.size}, " +
                    "dbResultCount=${upsertResult.totalCount}",
            )
        }
        if (upsertResult.appliedNoticeKeys.size != upsertResult.insertedCount + upsertResult.updatedCount) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 DB 반영 key와 insert/update 건수가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, appliedKeyCount=${upsertResult.appliedNoticeKeys.size}, " +
                    "insertedCount=${upsertResult.insertedCount}, updatedCount=${upsertResult.updatedCount}",
            )
        }
        val preparedUpsertKeys = preparedResult.upsertCommands.map { it.key }.toSet()
        if (!preparedUpsertKeys.containsAll(upsertResult.appliedNoticeKeys)) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 DB 반영 key에 준비되지 않은 공고가 포함되어 있습니다. " +
                    "jobId=${claim.jobId}, sourcePayloadId=${preparedResult.sourcePayloadId}",
            )
        }
        val appliedCommands = preparedResult.upsertCommands.filter { it.key in upsertResult.appliedNoticeKeys }
        if (appliedCommands.size != upsertResult.appliedNoticeKeys.size) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 DB 반영 key와 recheck lifecycle 대상 건수가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, appliedKeyCount=${upsertResult.appliedNoticeKeys.size}, " +
                    "lifecycleTargetCount=${appliedCommands.size}",
            )
        }
        bidNoticeResultRecheckLifecyclePort.synchronizeAppliedNotices(appliedCommands, preparedResult.processedAt)
        val attachmentReplacements =
            preparedResult.attachmentReplacements.filter { it.noticeKey in upsertResult.appliedNoticeKeys }
        if (attachmentReplacements.size != upsertResult.appliedNoticeKeys.size) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 DB 반영 key와 첨부파일 교체 대상 건수가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, appliedKeyCount=${upsertResult.appliedNoticeKeys.size}, " +
                    "attachmentReplacementCount=${attachmentReplacements.size}",
            )
        }
        attachmentPersistencePort.replaceAll(attachmentReplacements)
        recordCollectionRunNotices(preparedResult, upsertResult.activeNoticeKeys)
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

    private fun validateUpsertCommands(preparedResult: BidNoticeListSourcePayloadPreparedResult.Page) {
        val uniqueKeyCount =
            preparedResult.upsertCommands
                .map { it.key }
                .distinct()
                .size
        if (uniqueKeyCount != preparedResult.upsertCommands.size) {
            throw NaraSourcePayloadJobPermanentException(
                "준비된 공고 저장 대상에 중복 key가 있습니다. sourcePayloadId=${preparedResult.sourcePayloadId}",
            )
        }
        val upsertKeys = preparedResult.upsertCommands.map { it.key }.toSet()
        val attachmentKeys = preparedResult.attachmentReplacements.map { it.noticeKey }
        if (attachmentKeys.size != preparedResult.attachmentReplacements.distinctBy { it.noticeKey }.size ||
            attachmentKeys.toSet() != upsertKeys
        ) {
            throw NaraSourcePayloadJobPermanentException(
                "준비된 공고와 첨부파일 교체 대상 key가 일치하지 않습니다. sourcePayloadId=${preparedResult.sourcePayloadId}",
            )
        }
    }

    private fun recordCollectionRunNotices(
        preparedResult: BidNoticeListSourcePayloadPreparedResult.Page,
        activeNoticeKeys: Set<BidNoticeSourceKey>,
    ) {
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
                noticeKeys = activeNoticeKeys.toList(),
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
