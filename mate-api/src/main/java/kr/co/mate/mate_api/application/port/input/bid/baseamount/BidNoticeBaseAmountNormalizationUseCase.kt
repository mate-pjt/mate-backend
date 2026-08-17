package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult

/** 준비가 끝난 기초금액 payload를 finalizer transaction 안에서 정규화하는 application 경계다. */
fun interface BidNoticeBaseAmountNormalizationUseCase {
    /** 상태·공식 값·A값·실패를 정책에 따라 반영하고 Job 완료용 처리 건수를 반환한다. */
    fun normalize(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNormalizeResult
}
