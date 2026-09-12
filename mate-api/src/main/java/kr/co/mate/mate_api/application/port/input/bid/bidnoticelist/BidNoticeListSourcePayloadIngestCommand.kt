package kr.co.mate.mate_api.application.port.input.bid.bidnoticelist

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * Airflow가 나라장터 공고 목록 원문 JSON을 backend에 저장할 때 application service로 넘기는 값이다.
 *
 * collectionRunId/collectionOperation은 MAT-26 수집 실행 흐름에서만 사용한다.
 * 기존 단독 저장 요청도 계속 받을 수 있도록 둘 다 nullable로 둔다.
 */
data class BidNoticeListSourcePayloadIngestCommand(
    val source: String,
    val operation: NaraSourceOperation,
    val collectionMode: SourceCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    // 실제 bound run에서는 최초 claim의 owner가 필수다. null 자체가 legacy 판정은 아니다.
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)
