package kr.co.mate.mate_api.application.port.out.bid.participationregion.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * DB에 저장된 참가가능지역 원문 JSON 저장 데이터를 application service로 돌려줄 때 사용하는 result다.
 */
data class BidNoticeParticipationRegionSourcePayloadResult(
    val id: Long,
    val requestKey: String,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    val status: BidNoticeParticipationRegionSourcePayloadStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val errorMessage: String?,
    val duplicate: Boolean,
)
