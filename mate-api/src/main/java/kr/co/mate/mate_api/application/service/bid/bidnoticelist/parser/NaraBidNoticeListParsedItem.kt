package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 정규화 가능한 나라장터 공고 원본 item이다.
 *
 * S8-4 mapper가 rawItemJson에서 실제 도메인 값 변환을 수행하고, parser는 변환 가능한 최소 조건만 보장한다.
 */
data class NaraBidNoticeListParsedItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidType: BidType,
    val sourceVersionAt: OffsetDateTime,
    val sourceItemKey: String,
    val attachments: List<NaraBidNoticeListParsedAttachment> = emptyList(),
    val rawItemJson: JsonNode,
)

data class NaraBidNoticeListParsedAttachment(
    val fileOrder: Int,
    val fileName: String,
    val fileUrl: String,
)
