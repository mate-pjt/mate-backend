package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import java.time.OffsetDateTime

/** 최신성 재검사를 통과한 요구조건 집합의 파생 snapshot 동기화 명령이다. */
data class BidNoticeLicenseLimitInclusionBackfillCommand(
    val requirementIds: List<Long>,
    val synchronizedAt: OffsetDateTime,
)
