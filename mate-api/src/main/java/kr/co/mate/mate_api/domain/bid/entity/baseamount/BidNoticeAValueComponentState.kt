package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion

/** A 상태와 구성항목 정의의 결합 식별자다. */
data class BidNoticeAValueComponentKey(
    val aValueId: Long,
    val componentDefinitionId: Long,
)

/** 저장된 A 구성항목의 최신성 판정 값과 식별자를 함께 제공한다. */
data class BidNoticeAValueComponentState(
    val key: BidNoticeAValueComponentKey,
    val version: BidNoticeAValueComponentVersion,
)
