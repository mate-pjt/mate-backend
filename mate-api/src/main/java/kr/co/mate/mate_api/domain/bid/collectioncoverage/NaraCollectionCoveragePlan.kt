package kr.co.mate.mate_api.domain.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import java.time.Duration
import java.time.Instant

/** 한 실행에서 증명할 목록 조회 범위다. 원본 API가 표현할 수 있는 분 경계의 반개구간만 허용한다. */
data class NaraCollectionCoveragePlan(
    val version: Int,
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val pageSize: Int,
    val expectedGroups: Set<NaraCollectionCoverageGroup>,
) {
    init {
        require(version == 1)
        require(windowStart.nano == 0 && windowStart.epochSecond % 60 == 0L)
        require(windowEndExclusive.nano == 0 && windowEndExclusive.epochSecond % 60 == 0L)
        require(windowStart < windowEndExclusive)
        require(Duration.between(windowStart, windowEndExclusive) <= Duration.ofDays(31))
        require(pageSize in 1..1_000)
        require(expectedGroups.size in 1..6)
        require(expectedGroups.all { it.queryType in setOf(NaraBidNoticeQueryType.REGISTERED_AT, NaraBidNoticeQueryType.CHANGED_AT) })
    }
}

/** 업무별 원본 목록 operation과 등록·변경 조회 기준의 조합이다. */
data class NaraCollectionCoverageGroup(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
)
