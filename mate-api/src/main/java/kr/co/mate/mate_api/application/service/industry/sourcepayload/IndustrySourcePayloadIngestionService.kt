package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.service.industry.sourcepayload.event.IndustrySourcePayloadReceivedPayload
import kr.co.mate.mate_api.application.service.industry.sync.IndustryMasterSyncPageContract
import kr.co.mate.mate_api.application.service.industry.sync.toSyncRunResult
import kr.co.mate.mate_api.application.service.nara.countNaraResponseItems
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 접수 TX에서는 원문·Job·연결만 만든다. 긴 해석과 마스터 저장은 공통 worker가 담당한다. */
@Service
class IndustrySourcePayloadIngestionService(
    private val sourcePayloadPort: IndustrySourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val linkPort: IndustrySourcePayloadJobLinkPort,
    private val runs: IndustryMasterSyncRunPort,
    private val pageContract: IndustryMasterSyncPageContract,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : IndustrySourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: IndustrySourcePayloadIngestCommand): IndustrySourcePayloadIngestResult {
        if (command.source != "NARA" ||
            command.operation != "getIndstrytyBaseLawrgltInfoList" ||
            command.requestKey.isBlank() ||
            command.requestKey.length > 200 ||
            !command.requestParams.isObject ||
            !command.payloadJson.isObject ||
            (command.syncRunId == null) != (command.pageNo == null) ||
            command.syncRunId?.let { it <= 0 } == true ||
            command.pageNo?.let { it <= 0 } == true
        ) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        }
        val run =
            command.syncRunId?.let {
                runs.findById(it, true) ?: throw MateException(IndustryErrorCode.INDUSTRY_SYNC_RUN_NOT_FOUND)
            }
        run?.let { pageContract.validateIdentity(command, it) }
        sourcePayloadPort.findByRequestKey(command.requestKey)?.let { return existing(it, command) }
        val at = OffsetDateTime.now(clock)
        run?.let {
            if (it.isPublished) throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
            val metadata = pageContract.metadata(command, it)
            if (it.totalCount == null) runs.setMetadata(it.id, metadata.totalCount, metadata.expectedPageCount, at)
        }
        val job =
            processingJobPort.insertIfAbsent(
                NaraSourcePayloadJobInsertCommand(
                    NaraSourcePayloadType.INDUSTRY_MASTER,
                    "industry-master:initial:${command.requestKey}",
                    null,
                    null,
                    pageNo = command.pageNo,
                    itemCount = command.payloadJson.countNaraResponseItems(),
                    savedAt = at,
                ),
            )
        if (job.payloadType != NaraSourcePayloadType.INDUSTRY_MASTER || job.deletedAt != null) {
            throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
        }
        if (job.duplicate) {
            val raw =
                sourcePayloadPort.findByRequestKey(command.requestKey)
                    ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
            return existing(raw, command)
        }
        // 원문 current FK는 TX 종료 시 확인하므로 순환 연결도 하나의 접수로 확정된다.
        val raw =
            sourcePayloadPort.insertIfAbsent(
                command.toInsertCommand(clock.zone, job.jobId, at).copy(
                    contentHash = run?.let { pageContract.contentHash(command.payloadJson) },
                ),
            )
        if (raw.duplicate) throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
        linkPort.insert(IndustrySourcePayloadJobLinkResult(job.jobId, raw.id, null, "INITIAL", null, "industry-master-v3", at))
        events.publishEvent(MateEvent.create(IndustrySourcePayloadReceivedPayload(job.jobId), clock))
        return raw.toIngestResult(duplicate = false).copy(relationPublicationStatus = publicationStatus(raw.syncRunId))
    }

    /** FULL의 표시 날짜와 retry 시각은 identity에서 제외한다. 고정 조건은 잠근 회차와 이미 대조했다. */
    private fun existing(
        raw: IndustrySourcePayloadResult,
        command: IndustrySourcePayloadIngestCommand,
    ): IndustrySourcePayloadIngestResult {
        if (raw.source != command.source ||
            raw.operation != command.operation ||
            raw.syncRunId != command.syncRunId ||
            raw.pageNo != command.pageNo ||
            (raw.syncRunId == null && raw.requestParams != command.requestParams) ||
            (raw.syncRunId != null && raw.contentHash != pageContract.contentHash(command.payloadJson)) ||
            raw.payloadJson != command.payloadJson
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
        }
        val counts = raw.savedCounts
        return raw
            .toIngestResult(
                insertedCount = counts?.insertedMasterCount ?: 0,
                updatedCount = counts?.updatedMasterCount ?: 0,
                skippedCount = (counts?.skippedDeletedMasterCount ?: 0) + (counts?.skippedStaleMasterCount ?: 0),
                duplicate = true,
            ).copy(relationPublicationStatus = publicationStatus(raw.syncRunId))
    }

    /** run을 잠근 상태에서 현재 변경 번호를 대조해 만료된 BLOCKED 결과를 응답에 재사용하지 않는다. */
    private fun publicationStatus(runId: Long?): String =
        runId?.let {
            (runs.snapshot(it) ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID))
                .toSyncRunResult()
                .relationPublicationStatus
        } ?: "LEGACY_OBSERVATION_ONLY"
}
