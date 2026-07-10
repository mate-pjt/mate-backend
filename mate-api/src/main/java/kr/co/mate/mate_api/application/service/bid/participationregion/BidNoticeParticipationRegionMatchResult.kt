package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus

/**
 * 나라장터 원문 지역명을 내부 지역 마스터와 연결한 결과다.
 */
data class BidNoticeParticipationRegionMatchResult(
    val rawRegionName: String,
    val normalizedRegionName: String,
    val regionId: Long?,
    val regionCode: String?,
    val regionFullName: String?,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
)
