package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 자동 재확인 후보와 선택 과정의 제외 집계를 반환한다. */
data class BidNoticeBaseAmountCollectionTargetReadResult(
    val items: List<BidNoticeBaseAmountCollectionTargetReadModel>,
    /**
     * 마감일과 개찰일이 모두 없어 재확인을 끝낼 기준이 없는 활성 공고의 열린 재확인 수다.
     * 마감일만 없는 공고는 대상으로 고르지 않고 개찰일 기준으로 끝내므로 세지 않는다.
     */
    val missingBidEndDateCount: Long,
)

/** 공고 업무 유형이 포함된 기초금액 또는 A 자동 재확인 후보다. */
data class BidNoticeBaseAmountCollectionTargetReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidEndDate: OffsetDateTime,
    val nextCheckAt: OffsetDateTime,
    val readyAt: OffsetDateTime = nextCheckAt,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
)
