package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 자동 재확인 후보와 선택 과정의 제외 집계를 반환한다. */
data class BidNoticeBaseAmountCollectionTargetReadResult(
    val items: List<BidNoticeBaseAmountCollectionTargetReadModel>,
    /**
     * 마감일과 개찰일이 모두 없어 재확인을 끝낼 기준이 없는 활성 공고의 열린 재확인 수다.
     * 마감일만 없는 공고는 개찰일을 기준으로 확인하므로 세지 않는다.
     */
    val missingBidEndDateCount: Long,
)

/**
 * 공고 업무 유형이 포함된 기초금액 또는 A 자동 재확인 후보다.
 *
 * @property recheckBaseDate 재확인 기간을 세는 기준일. 마감일이고, 마감일이 없으면 개찰일이다.
 * @property firstCheck 기초금액을 아직 한 번도 확인하지 않아 사용자에게 공개되지 않은 공고인지 여부
 */
data class BidNoticeBaseAmountCollectionTargetReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val recheckBaseDate: OffsetDateTime,
    val nextCheckAt: OffsetDateTime,
    val readyAt: OffsetDateTime = nextCheckAt,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val firstCheck: Boolean = false,
)
