package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue

/** NOTICE 공식 값 저장에서 실제로 수행된 조건부 저장 종류다. */
enum class BidNoticeBaseAmountOfficialValueSaveResult {
    INSERTED,
    UPDATED,
    UNCHANGED,
}

/** 조건부 저장 결과와 이후 같은 batch 판정에 사용할 현재 공식 값을 함께 반환한다. */
data class BidNoticeBaseAmountOfficialValueSaveOutcome(
    val result: BidNoticeBaseAmountOfficialValueSaveResult,
    val value: BidNoticeBaseAmountOfficialValue,
)
