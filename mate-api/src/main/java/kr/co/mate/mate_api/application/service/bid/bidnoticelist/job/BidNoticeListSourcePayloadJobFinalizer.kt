package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckLifecyclePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeReannouncementHistoryConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseFailure
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventRecordingService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDeclaredRun
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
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
    private val constructionCapabilityLimitPersistencePort: BidNoticeConstructionCapabilityLimitPersistencePort,
    private val sourcePayloadFailurePort: BidNoticeListSourcePayloadFailurePort,
    private val collectionRunNoticePort: NaraCollectionRunNoticePort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val bidNoticeResultRecheckLifecyclePort: BidNoticeResultRecheckLifecyclePort,
    private val alertEventRecordingService: BidNoticeAlertEventRecordingService,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 처리 권한을 확보한 원문의 잠금 준비, 저장, 사건 기록, 완료 상태를 짧은 새 트랜잭션에서 함께 확정한다.
     *
     * @param claim 현재 처리 주체가 소유권을 확보한 원문 작업 정보
     * @param preparedResult 트랜잭션 밖에서 파싱·정규화를 마친 원문 처리 결과
     * @return 처리 권한이 여전히 유효해 완료했으면 true, 다른 처리 주체로 소유권이 넘어갔으면 false
     * @throws NaraSourcePayloadJobPermanentException 준비 결과가 모순되거나 기존 공고의 업무 유형·재공고 이력과 충돌할 때
     * @throws kr.co.mate.mate_api.global.exception.MateException 처리권·저장 연결 거절은 이미 쓴 공고·알림까지 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeListSourcePayloadPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        val lockedClaim = writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        // 파싱 결과가 다른 원문이나 실행의 자료이면 공고 저장을 시작하지 않는다.
        val declaredRun =
            (preparedResult as? BidNoticeListSourcePayloadPreparedResult.Page)?.let {
                NaraSourcePayloadJobDeclaredRun(it.collectionRunId, it.collectionOperation)
            }
        writeGuard.verifyListPrepared(guard, lockedClaim, preparedResult.sourcePayloadId, declaredRun)

        val completion =
            when (preparedResult) {
                is BidNoticeListSourcePayloadPreparedResult.Page -> finalizePage(lockedClaim, preparedResult)
                is BidNoticeListSourcePayloadPreparedResult.BatchFailure ->
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = lockedClaim.jobId,
                        processingToken = lockedClaim.processingToken,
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
        // 공고 잠금 대기와 같은 TX의 알림 기록 뒤에도 권한이 유효해야 전체 결과를 commit한다.
        writeGuard.finish(guard)
        return true
    }

    /** 실제 반영 공고에만 하위 자료 교체와 사건 기록을 적용한 뒤 한 페이지의 처리 결과를 만든다. */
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

        BidNoticeListReplacementConsistency.validatePrepared(preparedResult)
        if (preparedResult.upsertCommands.isNotEmpty()) {
            // 관련 번호의 처리 순서와 기존 공고를 먼저 확보해 동시 수집도 같은 이전 공고 관계를 보게 한다.
            alertEventRecordingService.prepareForNoticeUpsert(preparedResult.upsertCommands)
        }
        val upsertResult =
            try {
                bidNoticePersistencePort.upsertAll(preparedResult.upsertCommands)
            } catch (exception: BidNoticeBusinessTypeConflictException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문의 업무 유형이 기존 공고와 충돌합니다. " +
                        "sourcePayloadId=${preparedResult.sourcePayloadId}, cause=${exception.message}",
                )
            } catch (exception: BidNoticeReannouncementHistoryConflictException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문의 이전 공고번호가 이미 연결된 이력과 충돌합니다. " +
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
        val applied = BidNoticeListReplacementConsistency.selectApplied(preparedResult, upsertResult.appliedNoticeKeys)
        if (upsertResult.appliedNoticeKeys.isNotEmpty()) {
            alertEventRecordingService.recordAppliedNotices(
                preparedResult.upsertCommands,
                upsertResult.appliedNoticeKeys,
                preparedResult.processedAt,
            )
        }
        bidNoticeResultRecheckLifecyclePort.synchronizeAppliedNotices(applied.upsertCommands, preparedResult.processedAt)
        attachmentPersistencePort.replaceAll(applied.attachments)
        constructionCapabilityLimitPersistencePort.replaceAll(
            sourcePayloadId = preparedResult.sourcePayloadId,
            processedAt = preparedResult.processedAt,
            replacements = applied.constructionCapabilityLimits,
        )
        recordCollectionRunNotices(claim, preparedResult, upsertResult.activeNoticeKeys)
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

    /** 파싱 시점의 복사본이 아닌 잠긴 실제 job 소속으로 발견 공고를 기록한다. */
    private fun recordCollectionRunNotices(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeListSourcePayloadPreparedResult.Page,
        activeNoticeKeys: Set<BidNoticeSourceKey>,
    ) {
        val collectionRunId = claim.collectionRunId ?: return
        if (claim.collectionOperation != NaraCollectionRunOperation.BID_NOTICE_LIST) {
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
