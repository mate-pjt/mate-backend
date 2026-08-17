package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveOutcome
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue

/** 공고 NOTICE scope 공식 값의 잠금·조건부 저장을 담당하는 output port다. */
interface BidNoticeBaseAmountOfficialValuePort {
    /** 공고별 활성 NOTICE 공식 값을 조회한다. */
    fun findNoticeValues(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountOfficialValue>

    /** 공고 ID 순서로 기존 NOTICE 공식 값을 잠그고 domain 값으로 반환한다. */
    fun lockNoticeValues(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountOfficialValue>

    /** 이미 잠근 현재 값과 입력 sourceInputAt을 비교해 insert·update·unchanged 결과를 반환한다. */
    fun saveNoticeValue(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue?,
    ): BidNoticeBaseAmountOfficialValueSaveOutcome
}
