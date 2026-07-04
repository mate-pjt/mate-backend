package kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command

import java.time.OffsetDateTime

/**
 * 업종 원문 snapshot의 정규화 실패 결과를 저장할 때 사용하는 command다.
 */
data class IndustrySourcePayloadMarkFailedCommand(
    val id: Long,
    val processedAt: OffsetDateTime,
    val itemCount: Int,
    val processedItemCount: Int,
    val failedItemCount: Int,
    val errorMessage: String,
)
