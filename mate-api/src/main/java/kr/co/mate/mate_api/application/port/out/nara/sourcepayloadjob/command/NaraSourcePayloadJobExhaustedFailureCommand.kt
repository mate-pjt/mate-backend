package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** 잠근 최대 시도 소진 Job 하나를 최종 실패로 확정하기 위한 조건이다. */
data class NaraSourcePayloadJobExhaustedFailureCommand(
    val jobId: Long,
    val payloadType: NaraSourcePayloadType,
    val now: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
    val maxProcessingAttempts: Int,
    val errorMessage: String,
)
