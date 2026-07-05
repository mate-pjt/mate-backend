package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import java.time.OffsetDateTime

/**
 * 면허제한 원문 snapshot의 batch 실패 결과를 저장할 때 사용하는 command다.
 */
data class BidNoticeLicenseLimitSourcePayloadMarkFailedCommand(
    val id: Long,
    val processedAt: OffsetDateTime,
    val itemCount: Int,
    val errorMessage: String,
)
