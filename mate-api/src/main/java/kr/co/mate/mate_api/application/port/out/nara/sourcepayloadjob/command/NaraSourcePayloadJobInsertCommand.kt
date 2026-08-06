package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/**
 * 나라장터 원문 JSON 접수 시 공통 처리 Job을 처음 저장하는 값이다.
 */
data class NaraSourcePayloadJobInsertCommand(
    val payloadType: NaraSourcePayloadType,
    val requestKey: String,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
    val queryType: NaraBidNoticeQueryType? = null,
    val pageNo: Int?,
    val itemCount: Int,
    val savedAt: OffsetDateTime,
    val businessType: BidType? = null,
)
