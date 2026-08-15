package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionBackfillPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult
import org.springframework.stereotype.Repository

/** 최신성 재검사를 통과한 요구조건만 공통 snapshot writer에 전달한다. */
@Repository
class BidNoticeLicenseLimitInclusionBackfillPersistenceAdapter(
    private val writer: BidNoticeLicenseLimitInclusionSnapshotWriter,
) : BidNoticeLicenseLimitInclusionBackfillPort {
    override fun synchronize(command: BidNoticeLicenseLimitInclusionBackfillCommand): BidNoticeLicenseLimitInclusionSnapshotResult =
        writer.synchronize(command.requirementIds, command.synchronizedAt)
}
