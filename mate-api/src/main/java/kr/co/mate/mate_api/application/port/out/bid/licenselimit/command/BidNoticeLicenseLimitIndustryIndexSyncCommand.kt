package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import java.time.OffsetDateTime

/** 잠긴 공고들의 최신 면허제한 결과에서 ACTIVE 업종 색인을 다시 계산하는 명령이다. */
data class BidNoticeLicenseLimitIndustryIndexSyncCommand(
    val bidNoticeIds: Set<Long>,
    val synchronizedAt: OffsetDateTime,
)
