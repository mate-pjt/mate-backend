package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkProcessedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 업종 마스터 원문 저장과 즉시 정규화를 조립하는 application service다.
 *
 * 원문 snapshot은 `industry_source_payloads`에 먼저 저장하고,
 * 신규 요청이면 parser와 업종 마스터 저장 use case를 이어서 실행한다.
 */
@Service
class IndustrySourcePayloadIngestionService(
    private val sourcePayloadPort: IndustrySourcePayloadPort,
    private val payloadParser: NaraIndustryMasterPayloadParser,
    private val normalizationUseCase: IndustryMasterSourcePayloadNormalizationUseCase,
    private val clock: Clock,
) : IndustrySourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey가 이미 있으면 기존 결과를 반환하고, 신규 요청이면 원문 저장 후 정규화한다.
     */
    override fun ingest(command: IndustrySourcePayloadIngestCommand): IndustrySourcePayloadIngestResult {
        val saved = sourcePayloadPort.insertIfAbsent(command.toInsertCommand(clock.zone))
        if (saved.duplicate && saved.status != IndustrySourcePayloadStatus.RECEIVED) {
            return saved.toIngestResult(duplicate = true)
        }

        val payloadJson = if (saved.duplicate) saved.payloadJson else command.payloadJson

        return processSavedPayload(saved, payloadJson, duplicate = saved.duplicate)
    }

    /** 저장된 원문을 TX 밖에서 파싱하고 정규화 결과를 기록한다. duplicate여도 최초 수집 시각을 사용한다. */
    private fun processSavedPayload(
        saved: IndustrySourcePayloadResult,
        payloadJson: JsonNode,
        duplicate: Boolean,
    ): IndustrySourcePayloadIngestResult {
        // 원문 문법을 먼저 검증해 관계 일부만 저장되는 것을 막는다.
        val parseResult = payloadParser.parse(payloadJson)
        if (parseResult.batchFailure != null) {
            return sourcePayloadPort
                .markFailed(
                    IndustrySourcePayloadMarkFailedCommand(
                        id = saved.id,
                        processedAt = now(),
                        itemCount = parseResult.itemCount,
                        processedItemCount = 0,
                        failedItemCount = parseResult.itemCount,
                        errorMessage = parseResult.batchFailure.errorMessage,
                    ),
                ).toIngestResult(duplicate = duplicate)
        }

        return try {
            // 저장된 수집 근거로 마스터와 관계를 함께 확정한 뒤 원문 처리 결과를 기록한다.
            val upsertResult = normalizationUseCase.normalize(parseResult.parsedItems.toNormalizationCommand(saved.id, saved.fetchedAt))
            sourcePayloadPort
                .markProcessed(
                    IndustrySourcePayloadMarkProcessedCommand(
                        id = saved.id,
                        processedAt = now(),
                        itemCount = parseResult.itemCount,
                        processedItemCount = upsertResult.requestedCount,
                        failedItemCount = 0,
                    ),
                ).toIngestResult(
                    insertedCount = upsertResult.insertedCount,
                    updatedCount = upsertResult.updatedCount,
                    skippedCount = upsertResult.skippedDeletedCount,
                    duplicate = duplicate,
                )
        } catch (exception: Exception) {
            sourcePayloadPort.markFailed(
                IndustrySourcePayloadMarkFailedCommand(
                    id = saved.id,
                    processedAt = now(),
                    itemCount = parseResult.itemCount,
                    processedItemCount = 0,
                    failedItemCount = parseResult.itemCount,
                    errorMessage = exception.message ?: "업종 마스터 정규화 중 오류가 발생했습니다.",
                ),
            )
            throw exception
        }
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)
}
