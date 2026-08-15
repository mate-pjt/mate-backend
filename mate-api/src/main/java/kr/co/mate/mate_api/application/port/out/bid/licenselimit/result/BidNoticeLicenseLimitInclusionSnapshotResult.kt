package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

/** Job 건수와 분리된 업종 포함 관계 snapshot 동기화 관측값이다. */
data class BidNoticeLicenseLimitInclusionSnapshotResult(
    val requirementCount: Int,
    val activeSnapshotCount: Int,
    val legacyCompatibleSnapshotCount: Int,
    val updatedSnapshotCount: Int = 0,
)
