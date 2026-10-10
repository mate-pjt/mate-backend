package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

import java.util.UUID

/** 불변 원문의 현재 실패 시도를 예상하고 새 복구 요청을 식별하는 값이다. */
data class IndustrySourcePayloadReprocessCommand(
    val sourcePayloadId: Long,
    val reprocessKey: UUID,
    val expectedProcessingJobId: Long,
)
