package kr.co.mate.mate_api.application.port.out.bid.participationregion.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 파싱된 참가가능지역 item과 실패 목록을 DB 정규화 계층에 전달하는 command다.
 */
data class BidNoticeParticipationRegionNormalizeCommand(
    val sourcePayloadId: Long,
    val parsedItems: List<BidNoticeParticipationRegionNormalizeItem>,
    val itemFailures: List<BidNoticeParticipationRegionNormalizeFailure>,
    val itemCount: Int,
    val normalizedAt: OffsetDateTime,
)

/**
 * 정규화 저장 대상인 참가가능지역 item 한 건이다.
 */
data class BidNoticeParticipationRegionNormalizeItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceItemKey: String,
    val limitSequenceNo: Int?,
    val rawRegionName: String,
    val normalizedRegionName: String,
    val regionId: Long?,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
    val rawItemJson: JsonNode,
)

/**
 * parser가 item 단위로 발견한 실패를 DB 저장 계층에 전달하는 command 값이다.
 */
data class BidNoticeParticipationRegionNormalizeFailure(
    val itemIndex: Int,
    val sourceItemKey: String?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val rawRegionName: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
