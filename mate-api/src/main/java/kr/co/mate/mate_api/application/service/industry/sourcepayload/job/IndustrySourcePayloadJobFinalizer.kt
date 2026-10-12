package kr.co.mate.mate_api.application.service.industry.sourcepayload.job

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailureItem
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadSavedCounts
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.toNormalizationCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** Job→원문→업종 코드 잠금 순서로 기본 정보·실패 위치·보조 성과·종료 상태를 함께 확정한다. */
@Service
class IndustrySourcePayloadJobFinalizer(
    private val jobs: NaraSourcePayloadProcessingJobPort,
    private val guard: NaraSourcePayloadJobWriteGuard,
    private val raws: IndustrySourcePayloadPort,
    private val links: IndustrySourcePayloadJobLinkPort,
    private val failures: IndustrySourcePayloadFailurePort,
    private val normalization: IndustryMasterSourcePayloadNormalizationUseCase,
    private val clock: Clock,
) {
    /**
     * 파싱 후에도 현재 처리권과 원문 소속이 유효한 경우만 저장한다.
     * @param claim 공통 worker가 받은 Job/token
     * @param prepared TX 밖에서 계산한 같은 원문·파서의 결과
     * @return token을 잃었으면 false. 성공은 기본 처리 완료이며 관계 게시 완료가 아니다.
     * @throws MateException 원문/current/버전 불일치는 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        prepared: IndustrySourcePayloadPreparedResult,
    ): Boolean {
        val context = guard.beginOwned(claim) ?: return false
        val actual = jobs.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        guard.verifyLockedClaim(context, actual, claim.processingToken)
        val raw = raws.findById(prepared.sourcePayloadId, true) ?: invalid()
        val link = links.findByJobId(actual.jobId) ?: invalid()
        if (raw.processingJobId != actual.jobId ||
            link.sourcePayloadId != raw.id ||
            link.parserContractVersion != prepared.parserContractVersion ||
            raw.fetchedAt != prepared.sourceFetchedAt ||
            raw.itemCount != prepared.itemCount ||
            actual.itemCount != raw.itemCount
        ) {
            invalid()
        }
        val at = OffsetDateTime.now(clock)
        val parsed = prepared.parseResult
        val batchFailed = parsed.batchFailure != null
        if (!batchFailed && parsed.itemCount != raw.itemCount) invalid()
        // 관계를 보류해도 기본 정보가 유효하면 저장한다. 어느 경우에도 live 관계는 쓰지 않는다.
        val saved =
            if (batchFailed) {
                IndustryMasterUpsertResult.empty()
            } else {
                normalization.normalize(parsed.parsedItems.toNormalizationCommand(raw.id, raw.fetchedAt))
            }
        val failed = if (batchFailed) 0 else parsed.failedItemCount
        val succeeded = if (batchFailed) 0 else raw.itemCount - failed
        val savedMaster = Math.addExact(saved.insertedCount, saved.updatedCount)
        // 최신 기본 정보 때문에 생략된 항목도 유효한 기본 저장 근거다. 삭제된 업종의 생략은 회복 근거로 쓰지 않는다.
        val state =
            when {
                batchFailed -> NaraSourcePayloadJobStatus.FAILED
                failed == 0 -> NaraSourcePayloadJobStatus.PROCESSED
                succeeded > 0 || savedMaster > 0 || saved.skippedStaleCount > 0 -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                else -> NaraSourcePayloadJobStatus.FAILED
            }
        if (!batchFailed) {
            failures.save(
                raw.id,
                actual.jobId,
                parsed.itemFailures.map {
                    IndustrySourcePayloadFailureItem(it.itemIndex, it.groupIndex, it.scope, it.errorCode.name, it.errorField)
                },
                at,
            )
            links.saveResult(
                actual.jobId,
                IndustrySourcePayloadSavedCounts(
                    savedMaster,
                    parsed.deferredRelationItemCount,
                    saved.insertedCount,
                    saved.updatedCount,
                    saved.skippedDeletedCount,
                    saved.skippedStaleCount,
                ),
            )
        }
        // token 종료와 모든 도메인 결과를 같은 commit에 묶는다. 실패는 근거가 없는 item 실패를 만들지 않는다.
        check(
            jobs.complete(
                NaraSourcePayloadJobCompleteCommand(
                    actual.jobId,
                    actual.processingToken,
                    state,
                    raw.itemCount,
                    succeeded,
                    failed,
                    0,
                    at,
                    parsed.batchFailure?.errorCode?.name,
                ),
            ),
        )
        guard.finish(context)
        return true
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
