package kr.co.mate.mate_api.application.port.out.bid.participationregion.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON 저장 데이터를 처음 insert할 때 사용하는 command다.
 */
data class BidNoticeParticipationRegionSourcePayloadInsertCommand(
    val processingJobId: Long,
    val source: String,
    val operation: String,
    val requestKey: String,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val itemCount: Int,
    val savedAt: OffsetDateTime,
    val requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
)
