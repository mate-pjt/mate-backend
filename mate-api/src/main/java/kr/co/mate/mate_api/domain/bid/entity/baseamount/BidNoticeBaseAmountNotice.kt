package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 기초금액 원문 항목을 활성 공고에 대응시키는 공고번호·차수 식별자다. */
data class BidNoticeBaseAmountNoticeKey(
    val bidNtceNo: String,
    val bidNtceOrd: String,
)

/** 정규화 정책에 필요한 활성 공고 식별자, 업무 유형과 재확인 기준일(마감일, 없으면 개찰일)이다. */
data class BidNoticeBaseAmountNotice(
    val id: Long,
    val key: BidNoticeBaseAmountNoticeKey,
    val businessType: BidType,
    val recheckBaseDate: OffsetDateTime?,
)
