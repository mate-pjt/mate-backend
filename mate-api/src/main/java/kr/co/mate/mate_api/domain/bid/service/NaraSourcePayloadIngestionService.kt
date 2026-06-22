package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestRequest
import kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestResponse
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadIngestionRepository
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadInsertCommand
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadInsertResult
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
    private val repository: BidNoticeSourcePayloadIngestionRepository,
    private val clock: Clock,
) {
    @Transactional
    fun ingest(request: NaraSourcePayloadIngestRequest): NaraSourcePayloadIngestResponse {
        val result = repository.insertIfAbsent(request.toInsertCommand())

        return result.toResponse()
    }

    /**
     * 나라장터 목록 API는 결과가 여러 건이면 배열, 한 건이면 객체로 item을 내려줄 수 있다.
     * 원본 JSON을 도메인 DTO로 파싱하기 전 단계이므로 항목 내용은 해석하지 않고 개수만 계산한다.
     */
    private fun calculateItemCount(payloadJson: JsonNode): Int {
        val item =
            payloadJson
                .path("response")
                .path("body")
                .path("items")
                .path("item")

        return when {
            item.isArray -> item.size()
            item.isObject -> 1
            else -> 0
        }
    }

    /**
     * OffsetDateTime의 실제 순간을 유지한 채 애플리케이션 표준 시간대 기준 OffsetDateTime으로 변환한다.
     */
    private fun OffsetDateTime.toApplicationOffsetDateTime(): OffsetDateTime = atZoneSameInstant(clock.zone).toOffsetDateTime()

    private fun NaraSourcePayloadIngestRequest.toInsertCommand(): BidNoticeSourcePayloadInsertCommand =
        BidNoticeSourcePayloadInsertCommand(
            source = source,
            operation = operation,
            collectionMode = collectionMode,
            requestKey = requestKey,
            requestParams = requestParams,
            payloadJson = payloadJson,
            fetchedAt = fetchedAt.toApplicationOffsetDateTime(),
            itemCount = calculateItemCount(payloadJson),
        )

    private fun BidNoticeSourcePayloadInsertResult.toResponse(): NaraSourcePayloadIngestResponse =
        NaraSourcePayloadIngestResponse(
            id = id,
            requestKey = requestKey,
            status = status,
            duplicate = duplicate,
        )
}
