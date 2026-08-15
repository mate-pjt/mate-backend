package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import java.time.OffsetDateTime

/** 직접 정규화가 끝난 원문을 기준으로 파생 snapshot과 검색 색인을 동기화한다. */
data class BidNoticeLicenseLimitDerivedDataSyncCommand(
    val sourcePayloadId: Long,
    val synchronizedAt: OffsetDateTime,
)
