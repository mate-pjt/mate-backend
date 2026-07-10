package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus

/**
 * 공고에 걸린 참가가능지역 조건이다.
 *
 * 나라장터는 지역 코드 없이 지역명만 내려주므로 원문 지역명을 항상 보존하고,
 * 내부 지역 마스터와 매핑하지 못한 경우에는 regionId 없이 UNMATCHED 상태로 남긴다.
 *
 * jOOQ 기반 저장/조회에서는 객체 그래프를 자동으로 조립하지 않으므로 DB 식별자를 직접 들고 간다.
 */
class BidNoticeParticipationRegion(
    val bidNoticeId: Long,
    val rawRegionName: String,
    val regionId: Long? = null,
    val normalizedRegionName: String? = null,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus = BidNoticeParticipationRegionMappingStatus.UNMATCHED,
    val limitSequenceNo: Int? = null,
)
