package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult

/** 잠금 뒤 최신으로 확인된 요구조건에만 업종 포함 관계 snapshot을 다시 적용한다. */
interface BidNoticeLicenseLimitInclusionBackfillPort {
    fun synchronize(command: BidNoticeLicenseLimitInclusionBackfillCommand): BidNoticeLicenseLimitInclusionSnapshotResult
}
