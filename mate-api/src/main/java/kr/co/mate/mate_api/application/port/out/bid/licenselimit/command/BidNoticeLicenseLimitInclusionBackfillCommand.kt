package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import java.time.OffsetDateTime

/** current publication 원문 전체로 재검증한 요구조건 집합의 파생 snapshot 동기화 명령이다. */
data class BidNoticeLicenseLimitInclusionBackfillCommand(
    val requirementIds: List<Long>,
    val synchronizedAt: OffsetDateTime,
)
