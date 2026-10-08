package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessingUseCase
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.service.industry.sourcepayload.event.IndustrySourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 예상 Job을 먼저 잠가 서로 다른 복구 key가 현재 시도를 갈라놓지 못하게 한다. */
@Service
class IndustrySourcePayloadReprocessingService(
    private val raws: IndustrySourcePayloadPort,
    private val jobs: NaraSourcePayloadProcessingJobPort,
    private val links: IndustrySourcePayloadJobLinkPort,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : IndustrySourcePayloadReprocessingUseCase {
    @Transactional
    override fun reprocess(command: IndustrySourcePayloadReprocessCommand): IndustrySourcePayloadReprocessResult {
        if (command.sourcePayloadId <= 0 ||
            command.expectedProcessingJobId <= 0
        ) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        }
        links.findByReprocessKey(command.sourcePayloadId, command.reprocessKey)?.let { return replay(it, command) }
        // 기존 실행→원문 순서로 잠근 뒤 key를 재조회해 동시 동일 요청도 최초 후속 Job을 돌려준다.
        val previous =
            jobs.findStateForUpdate(command.expectedProcessingJobId)
                ?: throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_CONFLICT)
        val raw = raws.findById(command.sourcePayloadId, true) ?: throw MateException(IndustryErrorCode.INDUSTRY_SOURCE_PAYLOAD_NOT_FOUND)
        links.findByReprocessKey(raw.id, command.reprocessKey)?.let { return replay(it, command) }
        val link = links.findByJobId(previous.jobId) ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
        if (link.sourcePayloadId != raw.id ||
            raw.processingJobId != previous.jobId
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_CONFLICT)
        }
        if (previous.status !in setOf(NaraSourcePayloadJobStatus.FAILED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)) {
            throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_NOT_ALLOWED)
        }
        if (raw.publishedProcessingJobId != null) {
            throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_NOT_ALLOWED)
        }
        if (link.origin == "LEGACY" &&
            !links.isLegacyUnapplied(raw.id)
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_LEGACY_BASELINE_UNVERIFIED)
        }
        val at = OffsetDateTime.now(clock)
        val job =
            jobs.insertIfAbsent(
                NaraSourcePayloadJobInsertCommand(
                    NaraSourcePayloadType.INDUSTRY_MASTER,
                    "industry-master:reprocess:${raw.id}:${command.reprocessKey}",
                    null,
                    null,
                    pageNo = raw.pageNo,
                    itemCount = raw.itemCount,
                    savedAt = at,
                ),
            )
        if (job.duplicate ||
            job.payloadType != NaraSourcePayloadType.INDUSTRY_MASTER
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_CONFLICT)
        }
        links.insert(
            IndustrySourcePayloadJobLinkResult(
                job.jobId,
                raw.id,
                previous.jobId,
                "REPROCESS",
                command.reprocessKey,
                "industry-master-v2",
                at,
            ),
        )
        check(raws.changeCurrentJob(raw.id, previous.jobId, job.jobId))
        events.publishEvent(MateEvent.create(IndustrySourcePayloadReceivedPayload(job.jobId), clock))
        return IndustrySourcePayloadReprocessResult(raw.id, job.jobId, previous.jobId, command.reprocessKey, false, job.status.name)
    }

    /** 재사용 key가 같은 이전 Job을 가리킬 때만 이미 만들어진 시도의 현재 결과를 반환한다. */
    private fun replay(
        link: IndustrySourcePayloadJobLinkResult,
        command: IndustrySourcePayloadReprocessCommand,
    ): IndustrySourcePayloadReprocessResult {
        if (link.priorProcessingJobId != command.expectedProcessingJobId) throw MateException(IndustryErrorCode.INDUSTRY_REPROCESS_CONFLICT)
        // 원문 잠금 뒤 후속 Job을 잠그면 worker와 역순이므로 중복 응답은 추가 잠금을 얻지 않는다.
        val status =
            links.findAttemptStatus(link.processingJobId) ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
        return IndustrySourcePayloadReprocessResult(
            link.sourcePayloadId,
            link.processingJobId,
            command.expectedProcessingJobId,
            command.reprocessKey,
            true,
            status,
        )
    }
}
