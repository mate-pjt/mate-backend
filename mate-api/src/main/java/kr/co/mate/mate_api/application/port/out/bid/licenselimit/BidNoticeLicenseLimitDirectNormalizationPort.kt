package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult

/** 나라장터 면허제한 응답을 직접 정규화한 그룹·요건·허용업종·실패를 저장한다. */
interface BidNoticeLicenseLimitDirectNormalizationPort {
    fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult
}
