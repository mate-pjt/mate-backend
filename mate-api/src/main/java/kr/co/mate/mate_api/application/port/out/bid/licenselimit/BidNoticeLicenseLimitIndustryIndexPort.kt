package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitIndustryIndexResult

/** 최신 면허제한 원문에서 계산한 최종 ACTIVE 업종 검색 색인을 동기화한다. */
interface BidNoticeLicenseLimitIndustryIndexPort {
    fun synchronize(command: BidNoticeLicenseLimitDerivedDataSyncCommand): BidNoticeLicenseLimitIndustryIndexResult

    fun synchronize(command: BidNoticeLicenseLimitIndustryIndexSyncCommand): BidNoticeLicenseLimitIndustryIndexResult
}
