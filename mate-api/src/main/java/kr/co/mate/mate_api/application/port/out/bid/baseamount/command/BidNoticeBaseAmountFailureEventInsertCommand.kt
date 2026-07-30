package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

/** 대상별 기술 실패 감사 이력을 최초 한 번 저장하기 위한 값이다. */
data class BidNoticeBaseAmountFailureEventInsertCommand(
    val requestKey: String,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)
