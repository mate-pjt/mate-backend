package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType

/** 한 번의 최종 기술 실패를 대상 상태에 반영하기 위한 애플리케이션 내부 값이다. */
data class BidNoticeBaseAmountTechnicalFailureCommand(
    val requestKey: String,
    val collectionRunId: Long,
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val failureSource: BidNoticeBaseAmountCollectionFailureSource,
    val processingJobId: Long?,
    val errorCode: String,
    val errorMessage: String,
)
