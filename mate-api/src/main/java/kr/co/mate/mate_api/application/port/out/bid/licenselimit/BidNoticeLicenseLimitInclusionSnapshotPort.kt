package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult

/** 직접 정규화된 요건에 현재 공식 업종 포함 관계를 snapshot으로 고정한다. */
interface BidNoticeLicenseLimitInclusionSnapshotPort {
    fun synchronize(command: BidNoticeLicenseLimitDerivedDataSyncCommand): BidNoticeLicenseLimitInclusionSnapshotResult
}
