package kr.co.mate.mate_api.application.port.input.bid.participationregion

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON 저장을 위해 web adapter나 내부 caller가 application service로 전달하는 command다.
 */
data class BidNoticeParticipationRegionSourcePayloadIngestCommand(
    val source: String,
    val operation: String,
    val requestKey: String,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)
