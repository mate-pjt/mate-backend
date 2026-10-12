package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustryProcessingFailureResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadFailuresResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadProcessingQueryUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadProcessingResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.service.industry.sync.toSyncRunResult
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** current Job과 업종 성과를 같은 읽기 snapshot에서 제공한다. 공통 쓰기 guard의 격리 수준은 바꾸지 않는다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class IndustrySourcePayloadProcessingQueryService(
    private val raws: IndustrySourcePayloadPort,
    private val links: IndustrySourcePayloadJobLinkPort,
    private val failurePort: IndustrySourcePayloadFailurePort,
    private val runs: IndustryMasterSyncRunPort,
) : IndustrySourcePayloadProcessingQueryUseCase {
    override fun get(sourcePayloadId: Long): IndustrySourcePayloadProcessingResult {
        if (sourcePayloadId <= 0) throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        val raw = raws.findById(sourcePayloadId) ?: throw MateException(IndustryErrorCode.INDUSTRY_SOURCE_PAYLOAD_NOT_FOUND)
        val link = links.findByJobId(raw.processingJobId) ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
        val c = link.counts
        return IndustrySourcePayloadProcessingResult(
            raw.id,
            raw.processingJobId,
            raw.jobStatus.name,
            raw.itemCount,
            raw.processedItemCount,
            raw.failedItemCount,
            c != null,
            c?.savedMasterItemCount,
            c?.deferredRelationItemCount,
            c?.insertedMasterCount,
            c?.updatedMasterCount,
            c?.skippedDeletedMasterCount,
            c?.skippedStaleMasterCount,
            raw.syncRunId?.let {
                (runs.snapshot(it) ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID))
                    .toSyncRunResult()
                    .relationPublicationStatus
            } ?: "LEGACY_OBSERVATION_ONLY",
        )
    }

    override fun failures(
        sourcePayloadId: Long,
        processingJobId: Long,
        afterFailureId: Long?,
        size: Int,
        validationRevision: Long?,
    ): IndustrySourcePayloadFailuresResult {
        if (sourcePayloadId <= 0 ||
            processingJobId <= 0 ||
            size !in 1..200 ||
            (afterFailureId != null && afterFailureId <= 0) ||
            (validationRevision != null && validationRevision < 0)
        ) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        }
        val raw = raws.findById(sourcePayloadId) ?: throw MateException(IndustryErrorCode.INDUSTRY_SOURCE_PAYLOAD_NOT_FOUND)
        if (links.findByJobId(processingJobId)?.sourcePayloadId !=
            sourcePayloadId
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_ATTEMPT_NOT_FOUND)
        }
        // 원문/Job 귀속을 먼저 확인한 뒤 같은 읽기 snapshot의 현재 검산만 선택한다.
        if (validationRevision != null) {
            val runId = raw.syncRunId ?: throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            val current = runs.snapshot(runId) ?: throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            if (current.run.parserContractVersion == "industry-master-v2") {
                throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            }
            if (current.run.parserContractVersion != "industry-master-v3" ||
                current.run.validationRevision != validationRevision ||
                current.revision != validationRevision ||
                raw.processingJobId != processingJobId
            ) {
                throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)
            }
        }
        val found = failurePort.find(sourcePayloadId, processingJobId, afterFailureId, size + 1, validationRevision)
        val items =
            found.take(size).map {
                IndustryProcessingFailureResult(it.failureId, it.itemIndex, it.groupIndex, it.scope, it.errorCode, it.errorField)
            }
        return IndustrySourcePayloadFailuresResult(items, if (found.size > size) items.last().failureId else null)
    }
}
