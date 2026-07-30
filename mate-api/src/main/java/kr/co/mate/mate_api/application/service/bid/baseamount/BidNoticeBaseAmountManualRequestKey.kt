package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.util.UUID

/** 수동 수집의 Collection Run과 원문 접수 멱등 키를 한 규칙으로 만든다. */
object BidNoticeBaseAmountManualRequestKey {
    fun collectionRunKey(manualExecutionId: UUID): String = "NARA:BASE_AMOUNT:MANUAL:$manualExecutionId"

    fun requestKey(
        collectionRunId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        bidNoticeId: Long,
    ): String = "BASE_AMOUNT_MANUAL:$collectionRunId:${targetType.name}:$bidNoticeId"
}
