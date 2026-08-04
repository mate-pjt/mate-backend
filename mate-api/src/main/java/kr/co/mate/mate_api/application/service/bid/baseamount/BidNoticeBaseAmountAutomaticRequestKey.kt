package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** 자동 단건 재확인의 의미가 같은 시각을 하나의 requestKey로 정규화한다. */
object BidNoticeBaseAmountAutomaticRequestKey {
    fun create(
        collectionRunId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        bidNoticeId: Long,
        nextCheckAt: OffsetDateTime,
    ): String =
        "BASE_AMOUNT_RECHECK:$collectionRunId:${targetType.name}:$bidNoticeId:" +
            DateTimeFormatter.ISO_INSTANT.format(nextCheckAt.toInstant())
}
