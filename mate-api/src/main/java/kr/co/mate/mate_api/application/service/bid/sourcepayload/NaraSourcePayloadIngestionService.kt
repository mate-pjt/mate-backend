package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.NaraSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.NaraSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.NaraSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadIngestionPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadInsertResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.event.SourcePayloadReceivedPayload
import kr.co.mate.mate_api.global.event.MateEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.OffsetDateTime

/**
 * Airflow가 전달한 나라장터 원본 응답을 멱등하게 저장한다.
 *
 * 동일한 requestKey가 여러 번 전달되어도 jOOQ의 ON CONFLICT DO NOTHING으로 기존 row를 정상 응답으로 반환한다.
 */
@Service
class NaraSourcePayloadIngestionService(
    private val repository: SourcePayloadIngestionPort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) : NaraSourcePayloadIngestionUseCase {
    @Transactional
    override fun ingest(command: NaraSourcePayloadIngestCommand): NaraSourcePayloadIngestResult {
        val result = repository.insertIfAbsent(command.toInsertCommand())

        if (!result.duplicate) {
            publishSourcePayloadReceived(result.id)
        }

        return result.toResult()
    }

    /**
     * 신규 payload만 commit 이후 정규화 대상으로 전달한다.
     * 중복 요청은 이미 처리 중이거나 처리된 payload이므로 이벤트를 재발행하지 않는다.
     */
    private fun publishSourcePayloadReceived(sourcePayloadId: Long) {
        eventPublisher.publishEvent(
            MateEvent.create(
                payload = SourcePayloadReceivedPayload(sourcePayloadId),
                clock = clock,
            ),
        )
    }

    /**
     * 나라장터 목록 API는 결과가 여러 건이면 배열, 한 건이면 객체로 item을 내려줄 수 있다.
     * 원본 JSON을 도메인 DTO로 파싱하기 전 단계이므로 항목 내용은 해석하지 않고 개수만 계산한다.
     */
    private fun calculateItemCount(payloadJson: JsonNode): Int {
        val items =
            payloadJson
                .path("response")
                .path("body")
                .path("items")
        val item = items.path("item")

        return when {
            item.isArray -> item.size()
            item.isObject -> 1
            items.isArray -> items.size()
            else -> 0
        }
    }

    /**
     * OffsetDateTime의 실제 순간을 유지한 채 애플리케이션 표준 시간대 기준 OffsetDateTime으로 변환한다.
     */
    private fun OffsetDateTime.toApplicationOffsetDateTime(): OffsetDateTime = atZoneSameInstant(clock.zone).toOffsetDateTime()

    private fun NaraSourcePayloadIngestCommand.toInsertCommand(): SourcePayloadInsertCommand =
        SourcePayloadInsertCommand(
            source = source,
            operation = operation,
            collectionMode = collectionMode,
            requestKey = requestKey,
            requestParams = requestParams,
            payloadJson = payloadJson,
            fetchedAt = fetchedAt.toApplicationOffsetDateTime(),
            itemCount = calculateItemCount(payloadJson),
        )

    private fun SourcePayloadInsertResult.toResult(): NaraSourcePayloadIngestResult =
        NaraSourcePayloadIngestResult(
            id = id,
            requestKey = requestKey,
            status = status,
            duplicate = duplicate,
        )
}
